# NO_INTERNET=1 makes the app without the parts that talk to other computers, and so without Android's permission for
# that. build.sh, test.sh and tools/libs.sh send their lists of files through `kept`, which then leaves those parts out.
# A part that needs the internet adds itself here: its packages, whose folders in app/assets have the same names, and
# its name in app/manifest and libs.
INTERNET_PACKAGES='net|share'
INTERNET_PARTS='network'

kept() {
  if [ -z "${NO_INTERNET:-}" ]; then cat; return; fi
  grep -v -E "/dev/thorfiles/($INTERNET_PACKAGES)/|(^|/)($INTERNET_PARTS)\.(txt|pro|xml)$" || true
}
