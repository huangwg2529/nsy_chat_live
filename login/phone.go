package login

import (
	"errors"
	"fmt"
	"html/template"
	"net"
	"net/http"
	"regexp"
	"replive/config"
	"replive/model"
	"replive/rep_api"
	"strings"
	"sync"
	"time"
	"unicode"

	"github.com/nyaruka/phonenumbers"
	"google.golang.org/protobuf/proto"
)

const phoneUserAgent = "v4.8.1 23116PN5BC Android 12"

type phoneLoginState struct {
	mu       sync.Mutex
	client   *http.Client
	guest    string
	country  string
	number   string
	lastSent time.Time
	message  string
	result   chan error
}

var phoneLoginPage = template.Must(template.New("phone-login").Parse(`<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Replive 手机号登录</title><style>body{font-family:sans-serif;max-width:560px;margin:40px auto;padding:0 18px;color:#1f2937}form{margin:20px 0;padding:18px;border:1px solid #ddd;border-radius:12px}label{display:block;margin:10px 0}input{padding:9px;width:100%;box-sizing:border-box}button{padding:10px 16px;margin-top:8px}p{color:#4b5563}.ok{color:#087f5b}.err{color:#b42318}</style>
<h1>Replive 手机号登录</h1><p>仅支持已绑定 Replive 账号的手机号，不会注册新账号。</p>
{{if .Message}}<p class="{{.Class}}">{{.Message}}</p>{{end}}
<form method="post" action="/send"><h2>1. 获取验证码</h2><label>国际区号（例如日本 81、中国 86）<input name="country" value="{{.Country}}" required></label><label>手机号<input name="phone" value="{{.Phone}}" autocomplete="tel" required></label><button>发送短信验证码</button></form>
<form method="post" action="/login"><h2>2. 完成登录</h2><label>短信验证码<input name="code" inputmode="numeric" pattern="[0-9]{4,8}" autocomplete="one-time-code" required></label><button>登录</button></form>
`))

func RunPhoneLogin(configPath string, options Options) error {
	client, err := newHTTPClient(configPath, options.Proxy, debugLogger{enabled: options.Verbose})
	if err != nil {
		return err
	}
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return err
	}
	defer listener.Close()
	state := &phoneLoginState{client: client, result: make(chan error, 1)}
	mux := http.NewServeMux()
	render := func(w http.ResponseWriter) {
		state.mu.Lock()
		data := struct{ Message, Class, Country, Phone string }{Message: state.message, Country: state.country, Phone: state.number}
		if strings.Contains(state.message, "成功") {
			data.Class = "ok"
		} else {
			data.Class = "err"
		}
		state.message = ""
		state.mu.Unlock()
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_ = phoneLoginPage.Execute(w, data)
	}
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) { render(w) })
	mux.HandleFunc("/send", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		country, number, err := normalizePhone(r.FormValue("country"), r.FormValue("phone"))
		if err == nil {
			state.mu.Lock()
			tooSoon := !state.lastSent.IsZero() && time.Since(state.lastSent) < time.Minute
			state.mu.Unlock()
			if tooSoon {
				err = errors.New("请等待 60 秒后再发送验证码")
			}
		}
		if err == nil {
			err = state.sendCode(country, number)
		}
		state.mu.Lock()
		state.country, state.number = country, number
		if err != nil {
			state.message = err.Error()
		} else {
			state.message = "验证码已发送，请查看短信"
			state.lastSent = time.Now()
		}
		state.mu.Unlock()
		render(w)
	})
	mux.HandleFunc("/login", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		state.mu.Lock()
		country, number := state.country, state.number
		state.mu.Unlock()
		code := strings.TrimSpace(r.FormValue("code"))
		var err error
		if !regexp.MustCompile(`^[0-9]{4,8}$`).MatchString(code) {
			err = errors.New("请输入 4 到 8 位数字验证码")
		} else if country == "" || number == "" {
			err = errors.New("请先发送验证码")
		} else {
			err = state.login(configPath, country, number, code)
		}
		if err != nil {
			state.mu.Lock()
			state.message = err.Error()
			state.mu.Unlock()
			render(w)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write([]byte("<!doctype html><meta charset='utf-8'><h1>登录成功</h1><p>refresh token 已保存，可以关闭此页面。</p>"))
		select {
		case state.result <- nil:
		default:
		}
	})
	server := &http.Server{Handler: mux}
	go func() {
		if err := server.Serve(listener); err != nil && err != http.ErrServerClosed {
			state.result <- err
		}
	}()
	defer server.Close()
	url := "http://" + listener.Addr().String() + "/"
	fmt.Println("Opening Replive phone login in browser:", url)
	if err := OpenBrowser(url); err != nil {
		fmt.Println("Open this URL manually:", url)
	}
	select {
	case err := <-state.result:
		return err
	case <-time.After(10 * time.Minute):
		return errors.New("timed out waiting for phone login")
	}
}

func normalizePhone(country, phone string) (string, string, error) {
	country = strings.TrimPrefix(strings.TrimSpace(country), "+")
	if country == "" || strings.IndexFunc(country, func(r rune) bool { return r < '0' || r > '9' }) >= 0 {
		return "", "", errors.New("请输入有效的国际区号")
	}
	region := phonenumbers.GetRegionCodeForCountryCode(parseInt(country))
	if region == "ZZ" {
		return "", "", errors.New("无法识别该国际区号")
	}
	number, err := phonenumbers.Parse(strings.Map(func(r rune) rune {
		if unicode.IsSpace(r) || r == '-' || r == '(' || r == ')' {
			return -1
		}
		return r
	}, phone), region)
	if err != nil || int(number.GetCountryCode()) != parseInt(country) || !phonenumbers.IsPossibleNumber(number) || number.GetExtension() != "" {
		return "", "", errors.New("手机号与国际区号不匹配，或长度不正确")
	}
	return country, phonenumbers.GetNationalSignificantNumber(number), nil
}

func parseInt(s string) int {
	var n int
	for _, r := range s {
		n = n*10 + int(r-'0')
	}
	return n
}

func (s *phoneLoginState) options() rep_api.RequestOptions {
	return rep_api.RequestOptions{SkipAuthorization: true, ExtraHeaders: map[string]string{"User-Agent": phoneUserAgent, "X-Replive-Platform": "android", "X-Replive-Guest-Token": s.guest}}
}

func (s *phoneLoginState) ensureGuest() error {
	if s.guest != "" {
		return nil
	}
	body, err := proto.Marshal(&model.SignupAsGuestRequest{CountryCode: "JP", LanguageTag: "ja"})
	if err != nil {
		return err
	}
	resp, err := rep_api.PostRawWithClient(s.client, "user.v1.UserService/SignupAsGuest", body, rep_api.RequestOptions{SkipAuthorization: true, ExtraHeaders: map[string]string{"User-Agent": phoneUserAgent, "X-Replive-Platform": "android"}})
	if err != nil {
		return err
	}
	parsed := new(model.SignupAsGuestResponse)
	if err := proto.Unmarshal(resp, parsed); err != nil || parsed.GetGuestToken() == "" {
		return errors.New("没有取得登录前的访客会话")
	}
	s.guest = parsed.GetGuestToken()
	return nil
}

func (s *phoneLoginState) sendCode(country, number string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureGuest(); err != nil {
		return err
	}
	body, err := proto.Marshal(&model.SendAuthCodeRequest{PhoneCountryCode: country, MobilePhoneNumber: number, IsToRegister: false})
	if err != nil {
		return err
	}
	_, err = rep_api.PostRawWithClient(s.client, "user.v1.UserService/SendAuthCode", body, s.options())
	return err
}

func (s *phoneLoginState) login(configPath, country, number, code string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	body, err := proto.Marshal(&model.LoginBySMSRequest{PhoneCountryCode: country, MobilePhoneNumber: number, AuthCode: code})
	if err != nil {
		return err
	}
	resp, err := rep_api.PostRawWithClient(s.client, "user.v1.UserService/LoginBySMS", body, s.options())
	if err != nil {
		return err
	}
	parsed := new(model.LoginBySMSResponse)
	if err := proto.Unmarshal(resp, parsed); err != nil {
		return errors.New("登录服务响应格式异常")
	}
	if parsed.GetIsUnretirable() {
		return errors.New("账号处于删除或恢复状态，请先在原 App 确认")
	}
	if parsed.GetRefreshToken() == "" || parsed.GetAccessToken() == "" || parsed.GetUser() == nil || parsed.GetUser().GetUserId() == "" {
		return errors.New("没有取得原账号的完整登录会话")
	}
	return config.UpdateRefreshToken(parsed.GetRefreshToken())
}
