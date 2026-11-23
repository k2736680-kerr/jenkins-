#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "===== 1. 当前 Clash 进程 ====="
pgrep -fl 'verge-mihomo|clash-verge' | head -5

echo
echo "===== 2. 停止 Clash 内核（重启以加载 allow-lan）====="
sudo -n pkill -f 'verge-mihomo' 2>/dev/null && echo "sudo pkill OK" || {
  echo "sudo 免密不可用，尝试普通 pkill"
  pkill -f 'verge-mihomo' 2>/dev/null && echo "pkill OK" || echo "pkill 失败"
}
sleep 4
echo "--- 剩余 ---"
pgrep -fl 'verge-mihomo' | head -2 || echo "已停止"

echo
echo "===== 3. 重新启动 Clash Verge ====="
open -g -a "Clash Verge" 2>&1 && echo "open -g OK" || echo "open 失败"
echo "等待内核启动..."
for i in $(seq 1 20); do
  if pgrep -f 'verge-mihomo' >/dev/null 2>&1; then
    echo "内核已启动 (等待 $((i*2)) 秒)"
    break
  fi
  sleep 2
done
sleep 5

echo
echo "===== 4. 监听地址 ====="
netstat -an 2>/dev/null | grep LISTEN | grep 7897 | head -3
pgrep -fl 'verge-mihomo' | head -1
