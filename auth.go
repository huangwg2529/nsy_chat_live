package main

import (
	"context"
	"fmt"
	"replive/config"
	"replive/login"
	"replive/rep_api"
	"sync"

	"github.com/cloudwego/hertz/pkg/app"
	"github.com/cloudwego/hertz/pkg/app/server"
	"github.com/cloudwego/hertz/pkg/common/hlog"
	"github.com/cloudwego/hertz/pkg/protocol/consts"
)

const authenticationURL = "http://127.0.0.1:8888/api/auth/login"

var authenticationMu sync.Mutex

func logAuthenticationReminder() {
	hlog.Warnf("请跳转 %s 重新认证登录；本地查询和媒体服务继续运行", authenticationURL)
}

func registerAuthRoutes(h *server.Hertz, options appOptions) {
	h.GET("/api/auth/login", func(ctx context.Context, c *app.RequestContext) {
		c.Header("Cache-Control", "no-store")
		c.Data(consts.StatusOK, "text/html; charset=utf-8", []byte(`<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><title>Replive 重新认证</title>
<h1>Replive 重新认证</h1><p>本地查询和媒体服务继续运行。点击按钮后，将在此电脑打开配置的登录方式。</p>
<form method="post"><button type="submit">开始重新认证登录</button></form></html>`))
	})
	h.POST("/api/auth/login", func(ctx context.Context, c *app.RequestContext) {
		c.Header("Cache-Control", "no-store")
		if !startAuthentication(func() error { return authenticate(options) }) {
			c.String(consts.StatusConflict, "登录正在进行，请完成已打开的认证页面；超时后可重试。")
			return
		}
		c.Data(consts.StatusAccepted, "text/html; charset=utf-8", []byte(`<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><title>认证已启动</title>
<p>登录流程已启动，请在此电脑新打开的登录页面完成认证。结果会显示在服务终端。</p>
<a href="/api/auth/login">返回重新认证入口</a></html>`))
	})
}

func startInitialAuthentication(login func() error) {
	if config.HasRefreshToken() {
		return
	}
	hlog.Info("未配置 refresh token，自动发起首次登录，后台同步等待认证")
	logAuthenticationReminder()
	startAuthentication(login)
}

func startAuthentication(login func() error) bool {
	if !authenticationMu.TryLock() {
		return false
	}
	go func() {
		defer authenticationMu.Unlock()
		defer func() {
			if recovered := recover(); recovered != nil {
				hlog.Errorf("认证异常：%v；本地服务继续运行", recovered)
			}
		}()
		if err := login(); err != nil {
			hlog.Errorf("认证失败：%v；请返回 %s 重试", err, authenticationURL)
			return
		}
		hlog.Info("认证成功，后台同步可恢复")
	}()
	return true
}

func authenticate(options appOptions) error {
	var err error
	switch {
	case config.IsGoogleLoginProvider():
		err = login.RunGoogleLogin(options.ConfigPath, login.Options{})
	case config.IsTwitterLoginProvider():
		err = login.RunTwitterLogin(options.ConfigPath, login.Options{})
	case config.IsPhoneLoginProvider():
		err = login.RunPhoneLogin(options.ConfigPath, login.Options{})
	default:
		return fmt.Errorf("未识别的 login_provider: %s", config.Conf.LoginProvider)
	}
	if err != nil {
		return err
	}
	rep_api.ReplaceRefreshToken(config.Conf.RefreshToken)
	return nil
}
