# Signing-key management

Taiyoshi distinguishes **debug** and **release** signing absolutely.

## Policy

| | Debug | Release |
| --- | --- | --- |
| Key | Platform debug keystore (`~/.android/debug.keystore`), auto-provisioned by AGP | **Persistent release identity**, stored only as CI secrets |
| Purpose | Local development, CI structural checks | Anything handed to users |
| Lifetime | Temporary by design | Years; rotation is a deliberate, documented event |
| Where it may exist | Developer machine / CI runner disk (ephemeral) | GitHub Actions secret (encrypted); offline backup of the operator |
| Published? | Never | Only release-workflow artifacts, always signed with it |

**Hard rules enforced in code and workflows:**

1. **Release builds require the persistent identity.** `app/build.gradle.kts`
   fails `packageRelease` when `TAIYOSHI_STORE_*` env vars are absent,
   unless the developer explicitly passes
   `-Ptaiyoshi.allowUnsignedRelease=true` for local experiments. **No CI
   workflow sets that flag.**
2. **The release workflow fails closed.** `.github/workflows/release.yml`
   starts with a `preflight` job that exits non-zero when the
   `TAIYOSHI_STORE_B64` secret is missing. There is no ephemeral-key
   fallback on the release path — an auto-generated key can never reach
   a published artifact.
3. **CI structural checks are labeled and separated.** The CI job that
   exercises the release pipeline end-to-end signs with a throwaway
   1-day key named `CI Structural Check, OU=NOT-A-RELEASE`, uploads the
   output as `structural-apks-NOT-for-release` (7-day retention), and
   never feeds `gh release create`.
4. **No secret material is ever logged.** Workflows never `echo` secret
   values, never enable `set -x` around them, decode the keystore with
   `umask 077` into `$RUNNER_TEMP`, and pass passwords to Gradle via
   environment variables (not `-P` arguments, which appear in process
   listings).

## Provisioning the release key (operator steps)

> These steps are for the repository owner. The agent does not generate
> or hold the production key.

```bash
# 1. Generate the keystore ON A TRUSTED MACHINE (never in CI):
keytool -genkeypair -v \
  -keystore taiyoshi-release.keystore \
  -alias taiyoshi \
  -keyalg RSA -keysize 4096 -validity 10000

# 2. Store it offline (encrypted backup, password manager). Losing the
#    key without a backup means you can no to longer ship updates to
#    existing installs.

# 3. Publish it to CI as secrets (values never appear in logs):
gh secret set TAIYOSHI_STORE_B64 --body "$(base64 -w0 taiyoshi-release.keystore)"
gh secret set TAIYOSHI_STORE_PASSWORD   # prompt, do not pass on CLI where possible
gh secret set TAIYOSHI_KEY_ALIAS        # e.g. taiyoshi
gh secret set TAIYOSHI_KEY_PASSWORD

# 4. Delete the local copy if you do not need it; verify the pipeline:
git tag v0.1.0 && git push origin v0.1.0
```

## Rotation

1. Generate a new keystore as above; store both old and new offline.
2. Update the four secrets; run a release; verify `apksigner verify
   --print-certs` output shows the new SHA-256 in the workflow run.
3. Users must uninstall/reinstall (Android does not allow signature
   changes across updates) — coordinate via release notes.

## Google Play note

If Taiyoshi is ever distributed via Google Play, prefer **Play App
Signing**: enroll the upload key above (or a separate upload key) and
let Play manage the signing key delivered to devices.
