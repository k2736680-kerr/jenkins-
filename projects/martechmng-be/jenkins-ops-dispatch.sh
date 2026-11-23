#!/bin/bash
# SSH 强制命令。只识别白名单动作。
set -euo pipefail
cmd="${SSH_ORIGINAL_COMMAND:-}"
case "$cmd" in
  health)
    exec sudo -n /usr/local/sbin/jenkins-ops/health-check.sh
    ;;
  restart)
    exec sudo -n /usr/local/sbin/jenkins-ops/restart-service.sh
    ;;
  logs:100)
    exec sudo -n /usr/local/sbin/jenkins-ops/app-logs.sh 100
    ;;
  logs:500)
    exec sudo -n /usr/local/sbin/jenkins-ops/app-logs.sh 500
    ;;
  deploy)
    while IFS= read -r line || [ -n "$line" ]; do
      [ -z "$line" ] && continue
      key=${line%%=*}
      val=${line#*=}
      case "$key" in
        GIT_SHA|GIT_FULL|APIFOX_TOKEN|DINGTALK_WEBHOOK|REGISTRY_USER|REGISTRY_PASSWORD|DEPLOY_IMAGE|BUILD_URL)
          export "$key=$val"
          ;;
        *)
          echo "rejected field"
          exit 2
          ;;
      esac
    done
    exec sudo -n --preserve-env=GIT_SHA,GIT_FULL,APIFOX_TOKEN,DINGTALK_WEBHOOK,REGISTRY_USER,REGISTRY_PASSWORD,DEPLOY_IMAGE,BUILD_URL \
      /usr/local/sbin/jenkins-ops/test-env-deploy.sh
    ;;
  deploy-prod)
    while IFS= read -r line || [ -n "$line" ]; do
      [ -z "$line" ] && continue
      key=${line%%=*}
      val=${line#*=}
      case "$key" in
        GIT_SHA|GIT_FULL|APIFOX_TOKEN|DINGTALK_WEBHOOK|REGISTRY_USER|REGISTRY_PASSWORD|DEPLOY_IMAGE|BUILD_URL)
          export "$key=$val"
          ;;
        *)
          echo "rejected field"
          exit 2
          ;;
      esac
    done
    exec sudo -n --preserve-env=GIT_SHA,GIT_FULL,APIFOX_TOKEN,DINGTALK_WEBHOOK,REGISTRY_USER,REGISTRY_PASSWORD,DEPLOY_IMAGE,BUILD_URL \
      /usr/local/sbin/jenkins-ops/prod-env-deploy.sh
    ;;
  config-deploy)
    while IFS= read -r line || [ -n "$line" ]; do
      [ -z "$line" ] && continue
      key=${line%%=*}
      val=${line#*=}
      case "$key" in
        TARGET|DRY_RUN|CHANGE_NOTE|OPERATOR|BUILD_URL|CONFIG_B64)
          export "$key=$val"
          ;;
        *)
          echo "rejected field"
          exit 2
          ;;
      esac
    done
    exec sudo -n --preserve-env=TARGET,DRY_RUN,CHANGE_NOTE,OPERATOR,BUILD_URL,CONFIG_B64 \
      /usr/local/sbin/jenkins-ops/config-deploy.sh
    ;;
  *)
    echo "command not allowed"
    exit 2
    ;;
esac
