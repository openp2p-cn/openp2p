## Build
depends on Go 1.20.14, OpenJDK 17, Gradle 8.2, Android SDK 31 and NDK 21.4.7075529
```

go install golang.org/x/mobile/cmd/gomobile@7c4916698cc93475ebfea76748ee0faba2deb2a5
go install golang.org/x/mobile/cmd/gobind@7c4916698cc93475ebfea76748ee0faba2deb2a5
go get -v golang.org/x/mobile/bind@7c4916698cc93475ebfea76748ee0faba2deb2a5
gomobile bind -target android -androidapi 16 -o app/app/libs/openp2p.aar ./core
if [[ $? -ne 0 ]]; then
    echo "build error"
    exit 9
fi
echo "build ok"
echo "AAR and sources JAR written to app/app/libs"

edit app/app/build.gradle 
```
signingConfigs {
        release {
            storeFile file('YOUR-JKS-PATH')
            storePassword 'YOUR-PASSWORD'
            keyAlias 'openp2p.keys'
            keyPassword 'YOUR-PASSWORD'
        }
    }
```
cd app
./gradlew assembleRelease bundleRelease

```

## GitHub Actions Android signing

`Mobile Builds` uses a release keystore when these repository secrets are configured:

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded keystore file (`.jks` / `.p12`);
- `ANDROID_KEYSTORE_PASSWORD`: keystore password;
- `ANDROID_KEY_ALIAS`: signing key alias;
- `ANDROID_KEY_PASSWORD`: signing key password.

If the secrets are not configured, CI signs the release APK/AAB with the temporary Android debug key so the APK remains installable for testing. That debug signature is not stable across CI runs and must not be used for publishing; configure the secrets above for release builds. The workflow runs `apksigner verify` before uploading the Android artifact.
