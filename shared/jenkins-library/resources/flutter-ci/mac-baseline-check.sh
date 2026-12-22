#!/bin/bash
# 只读基线检查脚本：用于核对 mac-arm64（iOS 打包节点）工具链、磁盘与外网/DNS 连通性。
# 用法：
#   bash mac-baseline-check.sh
#   FLUTTER_EXPECT=3.41.8 bash mac-baseline-check.sh
set -uo pipefail

FLUTTER_EXPECT="${FLUTTER_EXPECT:-3.41.8}"
MIN_FREE_GB="${MIN_FREE_GB:-30}"
fail_count=0
warn_count=0

ok()   { printf '[OK]   %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; warn_count=$((warn_count + 1)); }
miss() { printf '[MISS] %s\n' "$1"; fail_count=$((fail_count + 1)); }

echo "=== mac-arm64 iOS 构建基线检查 ($(hostname)) ==="

# 1. 架构
arch="$(uname -m)"
if [ "$arch" = "arm64" ]; then
  ok "架构: $arch"
else
  warn "架构为 $arch（预期 arm64）"
fi

# 2. 磁盘余量
avail_kb="$(df -Pk / | awk 'NR==2 {print $4}')"
avail_gb=$((avail_kb / 1024 / 1024))
if [ "$avail_gb" -ge "$MIN_FREE_GB" ]; then
  ok "根分区可用空间: ${avail_gb} GB"
else
  warn "根分区可用空间偏低: ${avail_gb} GB（建议 >= ${MIN_FREE_GB} GB）"
fi

# 3. Xcode
if command -v xcodebuild >/dev/null 2>&1; then
  xc_path="$(xcode-select -p 2>/dev/null || true)"
  xc_ver="$(xcodebuild -version 2>/dev/null | tr '\n' ' ' | sed 's/  */ /g' || true)"
  if [ -n "$xc_ver" ]; then
    ok "Xcode (${xc_path}): ${xc_ver}"
  else
    miss "xcodebuild 执行失败（路径: ${xc_path:-unknown}）"
  fi
else
  miss "未找到 xcodebuild"
fi

# 4. Flutter
if command -v flutter >/dev/null 2>&1; then
  fl_ver="$(flutter --version 2>/dev/null | head -n 1 || true)"
  if echo "$fl_ver" | grep -q "$FLUTTER_EXPECT"; then
    ok "Flutter: ${fl_ver}"
  else
    warn "Flutter 已安装但版本非预期 ${FLUTTER_EXPECT}: ${fl_ver}"
  fi
else
  miss "未找到 flutter（检查 PATH 或 fvm）"
fi

# 5. Java / Ruby / Bundler / CocoaPods / xcodeproj
if command -v java >/dev/null 2>&1; then
  java_ver="$(java -version 2>&1 | head -n 1 || true)"
  ok "Java: ${java_ver}"
else
  warn "未找到 java（部分 Flutter 插件/工具链可能需要 JDK）"
fi

if command -v ruby >/dev/null 2>&1; then
  ruby_ver="$(ruby -v 2>/dev/null || true)"
  ok "Ruby: ${ruby_ver}"
else
  miss "未找到 ruby"
fi

if command -v bundle >/dev/null 2>&1; then
  ok "Bundler: $(bundle -v 2>/dev/null || true)"
else
  miss "未找到 bundler（需要 gem install bundler）"
fi

if command -v pod >/dev/null 2>&1; then
  ok "CocoaPods: $(pod --version 2>/dev/null || true)"
else
  miss "未找到 pod（需要安装 CocoaPods）"
fi

if command -v gem >/dev/null 2>&1 && gem list -i xcodeproj >/dev/null 2>&1; then
  ok "Ruby gem xcodeproj 已安装 ($(gem list '^xcodeproj$' | tr '\n' ' '))"
else
  warn "全局 Ruby 缺少 xcodeproj（Firebase Crashlytics 脚本直接调用 ruby 时需要）"
fi

# 6. DNS 与网络连通性
for host in \
  github.com \
  cdn.cocoapods.org \
  pub.dev \
  rubygems.org \
  api.appstoreconnect.apple.com \
  moyoung-cn-guangzhou.cr.volces.com
do
  if curl -sI --connect-timeout 8 --max-time 15 "https://${host}" >/dev/null 2>&1; then
    ok "HTTPS 可达: ${host}"
  else
    miss "DNS/HTTPS 不可达: ${host}"
  fi
done

echo "=== 检查完成: fail=${fail_count}, warn=${warn_count} ==="
if [ "$fail_count" -gt 0 ]; then
  exit 1
fi
