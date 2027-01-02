#!/bin/zsh
# release-files.sh: builds both Android apps and puts what a GitHub release needs in build/release, under the names the
# apps look for. Then: gh release upload vX.Y.Z -R HarryTheDingle/lumen build/release/*
#
# Each app has its APK and two .dm files (31: Android 12 and newer, 28: Android 9 to 11). Updates.kt installs the one for
# its Android with the APK, so the app is compiled there and then, rather than stuttering until the device next idles on
# charge. They only fit the APK they were built with: always upload the whole set from one run.
set -e
cd "${0:a:h}"
./gradlew -q :tv:assembleLumen3LumenRelease :phone:assembleLumen3LumenphoneRelease
out=build/release
rm -rf $out && mkdir -p $out
take() { # the app's name, its build folder
  cp $2/*-release.apk $out/$1.apk
  cp $2/baselineProfiles/0/*.dm $out/$1-31.dm
  cp $2/baselineProfiles/1/*.dm $out/$1-28.dm
}
take lumen-tv tv/build/outputs/apk/lumen3Lumen/release
take lumen-phone phone/build/outputs/apk/lumen3Lumenphone/release
ls -l $out
