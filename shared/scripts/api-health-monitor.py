#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
接口健康巡检脚本：定时请求指定接口，验证是否正常并打印结果。

默认每 5 秒请求一次 https://altair.moyoung.com/api/v1/hello

用法：
    python api-health-monitor.py                       # 每 5 秒一次，Ctrl+C 停止
    python api-health-monitor.py -n 10                 # 只跑 10 次
    python api-health-monitor.py -d 60                 # 跑 60 秒
    python api-health-monitor.py -i 2 -t 5             # 2 秒一次，超时 5 秒
    python api-health-monitor.py --log monitor.log     # 同时写日志文件

退出码：
    0  全部正常
    1  存在失败请求
    130 手动中断（Ctrl+C）
"""

import argparse
import json
import signal
import sys
import time
from datetime import datetime

try:
    import requests
except ImportError:
    sys.exit("缺少依赖：请先执行  pip install requests")

DEFAULT_URL = "https://altair.moyoung.com/api/v1/hello"
DEFAULT_INTERVAL = 5.0
DEFAULT_TIMEOUT = 10.0


def setup_stdout():
    """Windows 控制台默认 GBK，统一切到 UTF-8，避免中文/emoji 输出报错。"""
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


class Reporter:
    """统一输出：同时写控制台和可选的日志文件。"""

    def __init__(self, log_path=None):
        self.fh = None
        if log_path:
            self.fh = open(log_path, "a", encoding="utf-8")

    def __call__(self, text=""):
        print(text, flush=True)
        if self.fh:
            self.fh.write(text + "\n")
            self.fh.flush()

    def close(self):
        if self.fh:
            self.fh.close()


def check_once(session, url, timeout, expect_key):
    """请求一次接口，返回 (是否正常, 耗时秒, 描述)。"""
    started = time.perf_counter()
    try:
        resp = session.get(url, timeout=timeout)
    except requests.exceptions.Timeout:
        return False, time.perf_counter() - started, f"超时（>{timeout:g}s）"
    except requests.exceptions.SSLError as exc:
        return False, time.perf_counter() - started, f"SSL 错误：{exc}"
    except requests.exceptions.ConnectionError as exc:
        return False, time.perf_counter() - started, f"连接失败：{exc}"
    except requests.exceptions.RequestException as exc:
        return False, time.perf_counter() - started, f"请求异常：{exc}"

    elapsed = time.perf_counter() - started
    body = resp.text.strip()

    if not (200 <= resp.status_code < 300):
        return False, elapsed, f"HTTP {resp.status_code}，返回体：{body[:120]}"

    detail = f"HTTP {resp.status_code}"
    if expect_key:
        try:
            data = resp.json()
        except ValueError:
            return False, elapsed, f"HTTP {resp.status_code} 但响应不是合法 JSON：{body[:120]}"
        if not isinstance(data, dict) or expect_key not in data:
            return False, elapsed, f"HTTP {resp.status_code} 但缺少字段 {expect_key!r}：{body[:120]}"
        detail += f"  {expect_key}={data[expect_key]!r}"
    else:
        detail += f"  {body[:120]}"

    return True, elapsed, detail


def main():
    setup_stdout()

    parser = argparse.ArgumentParser(
        description="接口健康巡检：定时请求并验证接口是否正常。",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument("-u", "--url", default=DEFAULT_URL, help="目标接口地址")
    parser.add_argument("-i", "--interval", type=float, default=DEFAULT_INTERVAL,
                        help="请求间隔（秒）")
    parser.add_argument("-t", "--timeout", type=float, default=DEFAULT_TIMEOUT,
                        help="单次请求超时（秒）")
    parser.add_argument("-n", "--count", type=int, default=0,
                        help="执行次数，0 表示不限次数")
    parser.add_argument("-d", "--duration", type=float, default=0,
                        help="总运行时长（秒），0 表示不限时长")
    parser.add_argument("-k", "--expect-key", default="message",
                        help="要求响应 JSON 必须包含的字段，传空字符串则只校验 HTTP 状态码")
    parser.add_argument("-l", "--log", default=None, help="追加写入日志文件")
    args = parser.parse_args()

    if args.interval <= 0:
        sys.exit("--interval 必须大于 0")

    say = Reporter(args.log)
    session = requests.Session()
    session.headers.update({
        "User-Agent": "api-health-monitor/1.0",
        "Accept": "application/json",
    })

    say("=" * 78)
    say(f"接口巡检开始  {datetime.now():%Y-%m-%d %H:%M:%S}")
    say(f"目标地址：{args.url}")
    say(f"间隔 {args.interval:g}s ｜ 超时 {args.timeout:g}s ｜ "
        f"次数 {'不限' if args.count <= 0 else args.count} ｜ "
        f"时长 {'不限' if args.duration <= 0 else f'{args.duration:g}s'}")
    say("=" * 78)

    total = ok_count = fail_count = 0
    consecutive_fail = 0
    latencies = []
    exit_code = 0
    running = True

    def handle_stop(signum, frame):
        nonlocal running
        running = False
        raise KeyboardInterrupt

    signal.signal(signal.SIGINT, handle_stop)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, handle_stop)

    start_at = time.monotonic()
    next_at = start_at

    try:
        while running:
            total += 1
            ok, elapsed, detail = check_once(
                session, args.url, args.timeout, args.expect_key
            )
            latencies.append(elapsed)

            if ok:
                ok_count += 1
                consecutive_fail = 0
                tag = "[PASS]"
            else:
                fail_count += 1
                consecutive_fail += 1
                tag = "[FAIL]"
                exit_code = 1

            say(f"#{total:<4d} {datetime.now():%H:%M:%S} {tag} "
                f"{elapsed * 1000:7.0f} ms  {detail}")

            if consecutive_fail and consecutive_fail % 3 == 0:
                say(f"        ⚠ 已连续失败 {consecutive_fail} 次，请检查服务与网络")

            # 到达次数 / 时长上限则结束
            if args.count > 0 and total >= args.count:
                break
            if args.duration > 0 and time.monotonic() - start_at >= args.duration:
                break

            # 按固定节拍调度，避免请求耗时累积造成漂移
            next_at += args.interval
            sleep_for = next_at - time.monotonic()
            if sleep_for < 0:          # 上一轮耗时超过间隔，重置节拍
                next_at = time.monotonic()
                sleep_for = 0
            time.sleep(sleep_for)

    except KeyboardInterrupt:
        say("\n收到中断信号，停止巡检。")
    finally:
        session.close()
        elapsed_total = time.monotonic() - start_at
        say("-" * 78)
        say(f"巡检结束  {datetime.now():%Y-%m-%d %H:%M:%S}  用时 {elapsed_total:.1f}s")
        say(f"总计 {total} 次 ｜ 正常 {ok_count} ｜ 失败 {fail_count} ｜ "
            f"成功率 {ok_count / total * 100:.1f}%" if total else "总计 0 次")
        if latencies:
            say(f"耗时  min {min(latencies) * 1000:.0f} ms ｜ "
                f"avg {sum(latencies) / len(latencies) * 1000:.0f} ms ｜ "
                f"max {max(latencies) * 1000:.0f} ms")
        say("结论：" + ("接口正常 ✅" if fail_count == 0 and total else "存在异常 ❌"))
        say("-" * 78)
        say.close()

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
