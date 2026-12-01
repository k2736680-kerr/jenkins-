// 按固定间隔重复执行一个程序。
// 用法: loop <秒> <程序> [参数...]
// 子进程运行超过这个间隔会被结束，然后开始下一轮。
// 收到 SIGTERM 或 SIGINT 时转给子进程并退出。
package main

import (
	"log/slog"
	"os"
	"os/exec"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	"github.com/moyoung/api-go/internal/log"
)

func main() {
	log.Setup("vega-api-cleaner")

	if len(os.Args) < 3 {
		slog.Error("usage: loop <seconds> <command> [args...]")
		os.Exit(2)
	}
	sec, err := strconv.Atoi(os.Args[1])
	if err != nil || sec <= 0 {
		slog.Error("interval must be a positive number of seconds")
		os.Exit(2)
	}
	interval := time.Duration(sec) * time.Second
	args := os.Args[2:]
	sigs := make(chan os.Signal, 1)
	signal.Notify(sigs, syscall.SIGTERM, syscall.SIGINT)

	for {
		start := time.Now()
		cmd := exec.Command(args[0], args[1:]...)
		cmd.Stdout = os.Stdout
		cmd.Stderr = os.Stderr
		if err := cmd.Start(); err != nil {
			slog.Error("start failed", "err", err)
		} else if !waitChild(cmd, interval, sigs) {
			return
		}
		remain := interval - time.Since(start)
		if remain > 0 && !sleep(remain, sigs) {
			return
		}
	}
}

func waitChild(cmd *exec.Cmd, limit time.Duration, sigs <-chan os.Signal) bool {
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	timer := time.NewTimer(limit)
	defer timer.Stop()
	select {
	case err := <-done:
		if err != nil {
			slog.Error("command failed", "err", err)
		} else {
			slog.Info("command ok")
		}
		return true
	case <-timer.C:
		slog.Error("command exceeded interval, stopping it", "limit", limit.String())
		_ = cmd.Process.Signal(syscall.SIGTERM)
		select {
		case <-done:
		case <-time.After(10 * time.Second):
			_ = cmd.Process.Kill()
			<-done
		}
		return true
	case sig := <-sigs:
		slog.Info("signal, stopping child", "signal", sig.String())
		_ = cmd.Process.Signal(sig)
		<-done
		return false
	}
}

func sleep(d time.Duration, sigs <-chan os.Signal) bool {
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-timer.C:
		return true
	case sig := <-sigs:
		slog.Info("signal, exit", "signal", sig.String())
		return false
	}
}
