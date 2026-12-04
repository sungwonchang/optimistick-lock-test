#!/usr/bin/env bash
# 레인을 정해 Gradle 을 돌린다. 저장소 루트에서 부른다. DB 컨테이너(pgsql)가 떠 있어야 한다.
#
#   local/lane.sh <레인> <gradle 인자…>
#   예) local/lane.sh classic :lab-classic:test --tests '*StaleRow*'
#
# 레인마다 Gradle 프로젝트 캐시(.gradle-lane-<레인>)와 산출물(build-lane-<레인>)이 따로라서,
# 같은 작업 폴더에서 여러 빌드를 동시에 돌려도 서로의 컴파일 결과와 테스트 결과를 덮어쓰지 않는다.
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "usage: local/lane.sh <lane> <gradle args…>" >&2
  exit 2
fi

lane="$1"
shift

cd "$(dirname "${BASH_SOURCE[0]}")/.."
source local/use-jdk25.sh

exec ./gradlew --console=plain --project-cache-dir ".gradle-lane-$lane" "-Plab.lane=$lane" "$@"
