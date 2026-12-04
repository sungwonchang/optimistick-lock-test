#!/usr/bin/env bash
# Docker 만으로 전체 검증을 돌린다: PostgreSQL 17 컨테이너를 새로 띄우고 JDK 25 컨테이너에서 Gradle 테스트를 실행한다.
# 호스트에는 Docker 만 있으면 된다(JDK 불필요). 저장소 루트에서 부른다.
#
#   local/verify-in-docker.sh                    전체 테스트
#   local/verify-in-docker.sh :lab-classic:test  인자를 주면 그 Gradle 인자로 실행
#
# 끝나면 테스트별 증거는 evidence/<모듈>/ 에, DB 서버 로그는 evidence/postgres-server.log 에 남는다.
set -uo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

compose=(docker compose -f local/docker-compose.yml)

# 서버 로그를 이번 실행분만 남기려고 DB 컨테이너를 새로 만든다(데이터는 tmpfs 라 함께 초기화된다).
"${compose[@]}" rm --stop --force pgsql >/dev/null 2>&1
"${compose[@]}" up -d --wait pgsql || exit 1

# Git Bash 가 컨테이너 안 경로 인자를 Windows 경로로 바꾸지 못하게 한다.
export MSYS_NO_PATHCONV=1

if [ "$#" -gt 0 ]; then
  "${compose[@]}" --profile verify run --rm verify \
    ./gradlew --no-daemon --console=plain --project-cache-dir .gradle-lane-docker -Plab.lane=docker "$@"
else
  "${compose[@]}" --profile verify run --rm verify
fi
status=$?

mkdir -p evidence
"${compose[@]}" logs --no-color --no-log-prefix pgsql > evidence/postgres-server.log 2>&1

echo "verify exit status: $status"
exit $status
