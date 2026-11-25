// 按固定间隔重复执行一个程序。
// 用法: loop <秒> <程序> [参数...]
// 子进程运行超过这个间隔会被结束，然后开始下一轮。
// 收到 SIGTERM 或 SIGINT 时转给子进程并退出。
package main

import (
	"fmt"
	"os"
	"os/exec"
	"os/signal"
	"strconv"
	"syscall"
	"time"
)

func main() {
	if len(os.Args) < 3 {
		fmt.Fprintln(os.Stderr, "usage: loop <seconds> <command> [args...]")
		os.Exit(2)
	}
	sec, err := strconv.Atoi(os.Args[1])
	if err != nil || sec <= 0 {
		fmt.Fprintln(os.Stderr, "loop: interval must be a positive number of seconds")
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
			fmt.Fprintf(os.Stderr, "loop: start failed: %v\n", err)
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
			fmt.Fprintf(os.Stderr, "loop: command failed: %v\n", err)
		} else {
			fmt.Fprintln(os.Stderr, "loop: command ok")
		}
		return true
	case <-timer.C:
		fmt.Fprintf(os.Stderr, "loop: command exceeded %s, stopping it\n", limit)
		_ = cmd.Process.Signal(syscall.SIGTERM)
		select {
		case <-done:
		case <-time.After(10 * time.Second):
			_ = cmd.Process.Kill()
			<-done
		}
		return true
	case sig := <-sigs:
		fmt.Fprintf(os.Stderr, "loop: signal %s, stopping child\n", sig)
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
		fmt.Fprintf(os.Stderr, "loop: signal %s, exit\n", sig)
		return false
	}
}
