# Finds the JDK for build.sh and test.sh: JAVA_HOME_17, then CrossBar's, then the javac on the PATH.

# The shared tool folders are in ~ or ~/Documents.
tool() {
  local base
  for base in "$HOME" "$HOME/Documents"; do
    if [ -e "$base/$1" ]; then echo "$base/$1"; return; fi
  done
  echo "$HOME/$1"
}

JDK="${JAVA_HOME_17:-$(tool xmb-launcher/tools/jdk/Contents/Home)}"
if [ -x "$JDK/bin/javac" ]; then
  export JAVA_HOME="$JDK"
  export PATH="$JDK/bin:$PATH"
elif [ -n "${JAVA_HOME_17:-}" ] || ! javac -version >/dev/null 2>&1; then
  echo "No JDK in $JDK. Set JAVA_HOME_17 to a JDK 17 or newer." >&2
  exit 1
fi
