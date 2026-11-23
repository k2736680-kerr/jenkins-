#!/bin/bash
# Sync local jenkins-library mirror (used by Jenkins as file:// global library).
# Token is read from a chmod-600 file; never printed, never stored in repo.
set -u

TOKEN_FILE="/home/kerr/.jenkins-mirror/token"
MIRROR="/data/volumes/jenkins/jenkins-library-mirror"
LOG="/home/kerr/.jenkins-mirror/sync.log"

log() { echo "$(date '+%F %T') $*" >> "$LOG"; }

if [ ! -s "$TOKEN_FILE" ]; then
  log "ERROR: token file missing or empty ($TOKEN_FILE)"
  exit 1
fi
TOKEN=$(cat "$TOKEN_FILE")

log "=== sync start ==="

docker run --rm --user root -v /:/host alpine sh -c "
apk add --no-cache git >/dev/null 2>&1
git config --global --add safe.directory /host$MIRROR
cd /host$MIRROR || exit 1
git -c http.proxy=http://10.0.30.155:17888 pull --ff-only origin master 2>&1 | tail -5
echo PULL_RC=\${PIPESTATUS[0]}
chown -R 1000:1000 /host$MIRROR
echo CHOWN_DONE
" >> "$LOG" 2>&1

HEAD=$(docker exec jenkins git -C /var/jenkins_home/jenkins-library-mirror rev-parse HEAD 2>/dev/null)
log "=== sync done, HEAD=$HEAD ==="
