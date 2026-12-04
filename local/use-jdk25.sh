#!/usr/bin/env bash
# JDK 25 를 JAVA_HOME 에 맞춘다. bash · zsh · Windows Git Bash 용.
# 저장소 루트에서 `source local/use-jdk25.sh && ./gradlew …` 로 부른다. (source 로 불러야 지금 셸에 남는다)
#
# gradlew 는 JAVA_HOME 의 JVM(없으면 PATH 의 java)으로 뜨고 17 미만이면 바로 실패한다. toolchain(25)은 그 뒤에 적용된다.
# 찾는 순서: 지금 JAVA_HOME → macOS 에 설치된 JDK → IntelliJ(~/.jdks) · Gradle(~/.gradle/jdks)이 받아 둔 JDK → 리눅스 표준 위치.

_lab_is_jdk25() {
  "$1" -version 2>&1 | grep -q 'version "25'
}

if [ -n "${JAVA_HOME:-}" ] && _lab_is_jdk25 "$JAVA_HOME/bin/java" 2>/dev/null; then
  export JAVA_HOME
else
  _lab_found=""
  if [ -x /usr/libexec/java_home ]; then
    _lab_found="$(/usr/libexec/java_home -v 25 2>/dev/null || true)"
  fi
  if [ -z "$_lab_found" ]; then
    _lab_gradle_home="${GRADLE_USER_HOME:-$HOME/.gradle}"
    for _lab_dir in "$HOME"/.jdks/* "$_lab_gradle_home"/jdks/* "$_lab_gradle_home"/jdks/*/* /usr/lib/jvm/* /opt/java/*; do
      [ -d "$_lab_dir/bin" ] || continue
      if _lab_is_jdk25 "$_lab_dir/bin/java" 2>/dev/null; then
        _lab_found="$_lab_dir"
      fi
    done
  fi
  if [ -n "$_lab_found" ]; then
    export JAVA_HOME="$_lab_found"
  else
    echo "JDK 25 를 찾지 못했다. JDK 25 를 설치하거나 JAVA_HOME 을 직접 지정한다." >&2
    unset _lab_found _lab_dir _lab_gradle_home
    return 1 2>/dev/null || exit 1
  fi
fi

echo "JAVA_HOME=$JAVA_HOME"
unset _lab_found _lab_dir _lab_gradle_home
