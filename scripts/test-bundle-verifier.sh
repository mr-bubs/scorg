#!/usr/bin/env bash
set -euo pipefail
# Disposable fixture only; never use a production key or password here.
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/input/base/manifest"
printf 'synthetic manifest' > "$work/input/base/manifest/AndroidManifest.xml"
printf 'synthetic bundle configuration' > "$work/input/BundleConfig.pb"
(cd "$work/input" && jar cf "$work/unsigned.aab" .)
keytool -genkeypair -keystore "$work/test.p12" -storetype PKCS12 \
  -alias fixture -keyalg RSA -keysize 2048 -validity 1 \
  -dname CN=SigningVerifierFixture -storepass fixture-password -keypass fixture-password
digest="$(keytool -exportcert -keystore "$work/test.p12" -alias fixture -storepass fixture-password | sha256sum | cut -d' ' -f1)"
jarsigner -keystore "$work/test.p12" -storepass fixture-password \
  -signedjar "$work/signed.aab" "$work/unsigned.aab" fixture
verify() { java "$root/scripts/VerifyBundleSignature.java" "$1" "$2"; }
reject() {
  if verify "$1" "$2"; then echo "Unexpected verification success: $3" >&2; exit 1; fi
  echo "Rejected: $3"
}
verify "$work/signed.aab" "$digest"
reject "$work/signed.aab" "$(printf '%064d' 0)" wrong-certificate
reject "$work/unsigned.aab" "$digest" unsigned
cp "$work/signed.aab" "$work/extra.aab"
printf 'unsigned payload' > "$work/extra"
jar uf "$work/extra.aab" -C "$work" extra
reject "$work/extra.aab" "$digest" unsigned-added-entry
cp "$work/signed.aab" "$work/tampered.aab"
printf 'tampered payload' > "$work/input/BundleConfig.pb"
jar uf "$work/tampered.aab" -C "$work/input" BundleConfig.pb
reject "$work/tampered.aab" "$digest" changed-signed-entry
