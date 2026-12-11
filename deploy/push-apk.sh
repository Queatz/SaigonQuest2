#!/usr/bin/env bash
# Upload the release APK to the hitown.chat download host.
# Build the APK first: ./gradlew :app:androidApp:assembleRelease
# hitown.chat uses password auth only: run this in your own terminal so the
# password prompt appears (scp reads it from /dev/tty; one prompt).
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=deploy/lib.sh
source "$ROOT/deploy/lib.sh"

REMOTE_HOST=${APK_REMOTE_HOST:-root@hitown.chat}
REMOTE_DIR=${APK_REMOTE_DIR:-/root/ui}

APK_PATH="$ROOT/app/androidApp/build/outputs/apk/release/androidApp-release.apk"
[[ -f "$APK_PATH" ]] || die "APK not found at $APK_PATH (run ./gradlew :app:androidApp:assembleRelease)"

# /root/ui is shared with AiLaAi's distribution; its version-info/release-notes belong to that app.
# scp (not sftp -b): batch mode disables password prompts, and this host is password-auth only.
log "Uploading APK to $REMOTE_HOST:$REMOTE_DIR/saigontown.apk"
scp -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 \
  "$APK_PATH" "$REMOTE_HOST:$REMOTE_DIR/saigontown.apk"

log "Done. Deployed: $REMOTE_DIR/saigontown.apk"
