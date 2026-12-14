#!/usr/bin/env bash
# 웹 빌드(web/dist)를 cashbook-web PVC에 새 릴리스로 올리고 /web/current 링크를 바꾼다.
# 서버는 요청마다 파일을 읽으므로 재시작하지 않아도 바로 새 화면이 나온다.
set -euo pipefail
source "$(dirname "$0")/_lib.sh"

usage() {
  cat <<EOF
사용법: $0 [--skip-build] [--dist <디렉터리 또는 ZIP>] [--keep-releases <개수>]

옵션 없이 실행하면 web에서 npm ci와 npm run build를 실행한 뒤 web/dist를 올립니다.
  --skip-build           이미 빌드된 web/dist를 올립니다.
  --dist <경로>          지정한 디렉터리 또는 ZIP을 빌드 없이 올립니다.
  --keep-releases <개수> 현재 릴리스를 포함해 보관할 개수입니다 (기본 3).
  -h, --help             이 도움말을 표시합니다.
EOF
}

DIST="$REPO_DIR/web/dist"
KEEP=3
build=1
while (( $# )); do
  case "$1" in
    --skip-build)
      build=0
      shift
      ;;
    --dist)
      [[ -n "${2:-}" && "$2" != -* ]] || die "--dist에 디렉터리 또는 ZIP 경로를 지정하세요"
      DIST="$2"
      build=0
      shift 2
      ;;
    --keep-releases)
      [[ "${2:-}" =~ ^[1-9][0-9]*$ ]] || die "--keep-releases에 1 이상의 정수를 지정하세요"
      KEEP="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *) die "알 수 없는 옵션: $1 (--help 참고)" ;;
  esac
done

if (( build )); then
  (cd "$REPO_DIR/web" && npm ci && npm run build)
fi

dist_source="$DIST"
archive_dir=""
cleanup_archive() {
  if [[ -n "$archive_dir" ]]; then
    rm -rf -- "$archive_dir"
  fi
}
if [[ -f "$DIST" && "$DIST" == *.[zZ][iI][pP] ]]; then
  command -v unzip >/dev/null || die "ZIP을 올리려면 unzip이 필요합니다"
  archive_dir="$(mktemp -d)"
  trap cleanup_archive EXIT
  unzip -oq "$DIST" -d "$archive_dir" </dev/null || die "ZIP을 풀 수 없습니다: $DIST"
  DIST="$archive_dir"
  if [[ ! -f "$DIST/index.html" ]]; then
    shopt -s nullglob
    index_files=("$DIST"/*/index.html)
    [[ "${#index_files[@]}" == 1 ]] || die "ZIP 루트 또는 하나의 바로 아래 디렉터리에 index.html이 있어야 합니다: $dist_source"
    DIST="${index_files[0]%/index.html}"
  fi
fi
[[ -f "$DIST/index.html" ]] || die "웹 빌드의 index.html을 찾을 수 없습니다: $dist_source"

rev="$(git -C "$REPO_DIR" rev-parse --short HEAD 2>/dev/null || true)"
release="$(date -u +%Y%m%d-%H%M%S)${rev:+-$rev}"  # UTC: Job과 같은 기준으로 이름순 = 시간순

start_shell
trap 'stop_shell; cleanup_archive' EXIT

echo "업로드: $dist_source → cashbook-web:/web/releases/$release"
# 다 받은 뒤에 이름을 바꿔야 반쯤 올라간 릴리스를 가리키지 않는다. (COPYFILE_DISABLE: macOS의 ._ 파일 제외)
COPYFILE_DISABLE=1 tar -C "$DIST" -cf - . |
  kube exec -i "$SHELL_POD" -- sh -euc "
    mkdir -p /web/releases/.incoming-$release
    tar --warning=no-unknown-keyword -xf - -C /web/releases/.incoming-$release
    mv /web/releases/.incoming-$release /web/releases/$release"

kube exec "$SHELL_POD" -- sh -euc "
  cd /web
  ln -sfn releases/$release current.new
  mv -Tf current.new current
  cd releases
  # 이름이 시각으로 시작하므로 이름 역순 = 최신순 (tar가 디렉터리 mtime을 로컬 값으로 맞추므로 ls -t는 쓰지 않는다)
  ls -1 | sort -r | grep -vx '$release' | tail -n +$KEEP | xargs -r rm -rf
  find . -maxdepth 1 -name '.incoming-*' ! -name '.incoming-$release' -exec rm -rf {} +
  echo \"current -> \$(readlink /web/current)\"
  echo '남은 릴리스:'; ls -1 | sort -r"
