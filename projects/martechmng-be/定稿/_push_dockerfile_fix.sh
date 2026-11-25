#!/bin/bash
set -euo pipefail
docker cp jenkins:/var/jenkins_home/tmp-gh-token.env /tmp/tmp-gh-token.env 2>/dev/null || true
# token prepared by caller
set -a
. /tmp/tmp-gh-token.env
set +a
WORK=/tmp/martechmng-be-migrate
rm -rf "$WORK"
git clone --depth 5 -b chore/go-image-migrate "https://${GH_USER}:${GH_TOKEN}@github.com/Ad-Quanta/martechmng-be.git" "$WORK"
cp /tmp/martech-migrate-Dockerfile "$WORK/Dockerfile"
cd "$WORK"
git add Dockerfile
git -c user.name=jenkins-migrate -c user.email=jenkins-migrate@local commit -m "fix(Dockerfile): declare RUNTIME_IMAGE before FROM for multi-stage"
git push origin HEAD
git remote set-url origin https://github.com/Ad-Quanta/martechmng-be.git
rm -f /tmp/tmp-gh-token.env
echo PUSHED=$(git rev-parse --short HEAD)
