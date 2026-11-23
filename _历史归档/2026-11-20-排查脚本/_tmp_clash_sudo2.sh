#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
PW='5555'

echo "===== 1. 用 sudo 密码杀 Clash 内核 ====="
echo "$PW" | sudo -S -p '' pkill -f 'verge-mihomo' 2>/dev/null && echo "已杀" || echo "杀失败"
sleep 4
pgrep -f 'verge-mihomo' >/dev/null && echo "仍在运行" || echo "已停止"

echo
echo "===== 2. 直接后台启动 mihomo 内核（无需 GUI）====="
MIHOMO="/Applications/Clash Verge.app/Contents/MacOS/verge-mihomo"
CFG="$HOME/Library/Application Support/io.github.clash-verge-rev.clash-verge-rev/clash-verge.yaml"
DIR="$HOME/Library/Application Support/io.github.clash-verge-rev.clash-verge-rev"

if [ -x "$MIHOMO" ]; then
  echo "$PW" | sudo -S -p '' nohup "$MIHOMO" -d "$DIR" -f "$CFG" -ext-ctl-unix /tmp/verge/verge-mihomo.sock > /tmp/mihomo.log 2>&1 &
  echo "启动中..."
  sleep 8
else
  echo "内核不存在: $MIHOMO"
fi

echo
echo "===== 3. 检查监听 ====="
netstat -an 2>/dev/null | grep LISTEN | grep 7897 | head -3
echo "--- 日志 ---"
tail -5 /tmp/mihomo.log 2>/dev/null
