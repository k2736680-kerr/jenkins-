// jenkins-dingtalk-oidc adapts DingTalk OAuth2 (same flow as Alcor) into a
// minimal OIDC provider for Jenkins oic-auth and Grafana generic OAuth.
//
// Flow:
//
//	Jenkins/Grafana → /authorize → DingTalk login → /dingtalk/callback
//	      → client redirect_uri?code=...
//	Client → /token (id_token with sub=unionId) and /userinfo
//
// Avatars: Grafana has no per-user picture field. It fetches
// {gravatar_url}/{sha256(email)}. This process stores the DingTalk avatar URL
// keyed by that hash and serves the image at /avatar/{hash}.
package main

import (
	"bytes"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"image"
	_ "image/gif"
	"image/jpeg"
	_ "image/png"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type config struct {
	ListenAddr           string
	PublicURL            string
	DingTalkClientID     string
	DingTalkClientSecret string
	DingTalkRedirectURL  string
	OIDCClientID         string
	OIDCClientSecret     string
	AllowedRedirects     map[string]struct{}
	AvatarStore          string
}

type pendingAuth struct {
	JenkinsRedirect string
	JenkinsState    string
	Nonce           string
	Expires         time.Time
}

type dingUser struct {
	ID     string
	Name   string
	Email  string
	Avatar string
}

type cachedImage struct {
	body        []byte
	contentType string
	fetched     time.Time
}

type issuedCode struct {
	User    dingUser
	Nonce   string
	Expires time.Time
}

type issuedAccess struct {
	User    dingUser
	Expires time.Time
}

type server struct {
	cfg    config
	client *http.Client
	key    *rsa.PrivateKey
	kid    string

	mu          sync.Mutex
	pending     map[string]pendingAuth
	codes       map[string]issuedCode
	access      map[string]issuedAccess
	avatarURLs  map[string]string
	avatarCache map[string]cachedImage
}

func main() {
	cfg := loadConfig()
	if len(os.Args) > 1 && os.Args[1] == "backfill" {
		runBackfill(cfg)
		return
	}
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		log.Fatal(err)
	}
	sum := sha256.Sum256(key.N.Bytes())
	s := &server{
		cfg:         cfg,
		client:      &http.Client{Timeout: 15 * time.Second},
		key:         key,
		kid:         hex.EncodeToString(sum[:8]),
		pending:     map[string]pendingAuth{},
		codes:       map[string]issuedCode{},
		access:      map[string]issuedAccess{},
		avatarURLs:  map[string]string{},
		avatarCache: map[string]cachedImage{},
	}
	s.loadAvatars()
	mux := http.NewServeMux()
	mux.HandleFunc("/.well-known/openid-configuration", s.handleDiscovery)
	mux.HandleFunc("/jwks", s.handleJWKS)
	mux.HandleFunc("/authorize", s.handleAuthorize)
	mux.HandleFunc("/dingtalk/callback", s.handleDingTalkCallback)
	mux.HandleFunc("/token", s.handleToken)
	mux.HandleFunc("/userinfo", s.handleUserInfo)
	mux.HandleFunc("/avatar/", s.handleAvatar)
	mux.HandleFunc("/healthz", func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte("ok"))
	})
	log.Printf("jenkins-dingtalk-oidc listening on %s public=%s avatars=%d", cfg.ListenAddr, cfg.PublicURL, len(s.avatarURLs))
	log.Fatal(http.ListenAndServe(cfg.ListenAddr, mux))
}

func loadConfig() config {
	public := strings.TrimRight(envOr("PUBLIC_URL", "http://10.0.30.155:39323"), "/")
	redirects := map[string]struct{}{}
	for _, r := range strings.Split(envOr("ALLOWED_JENKINS_REDIRECTS", "http://10.0.30.155:39322/securityRealm/finishLogin,http://10.0.30.155:3002/login/generic_oauth"), ",") {
		r = strings.TrimSpace(r)
		if r != "" {
			redirects[r] = struct{}{}
		}
	}
	return config{
		ListenAddr:           envOr("LISTEN_ADDR", ":39323"),
		PublicURL:            public,
		DingTalkClientID:     mustEnv("DINGTALK_CLIENT_ID"),
		DingTalkClientSecret: mustEnv("DINGTALK_CLIENT_SECRET"),
		DingTalkRedirectURL:  envOr("DINGTALK_REDIRECT_URL", public+"/dingtalk/callback"),
		OIDCClientID:         envOr("OIDC_CLIENT_ID", "jenkins"),
		OIDCClientSecret:     envOr("OIDC_CLIENT_SECRET", "jenkins-oidc-change-me"),
		AllowedRedirects:     redirects,
		AvatarStore:          envOr("AVATAR_STORE", "/var/lib/jenkins-dingtalk-oidc/avatars.json"),
	}
}

func envOr(k, def string) string {
	if v := strings.TrimSpace(os.Getenv(k)); v != "" {
		return v
	}
	return def
}

func mustEnv(k string) string {
	v := strings.TrimSpace(os.Getenv(k))
	if v == "" {
		log.Fatalf("missing required env %s", k)
	}
	return v
}

func (s *server) handleDiscovery(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, map[string]any{
		"issuer":                                s.cfg.PublicURL,
		"authorization_endpoint":                s.cfg.PublicURL + "/authorize",
		"token_endpoint":                        s.cfg.PublicURL + "/token",
		"userinfo_endpoint":                     s.cfg.PublicURL + "/userinfo",
		"jwks_uri":                              s.cfg.PublicURL + "/jwks",
		"response_types_supported":              []string{"code"},
		"subject_types_supported":               []string{"public"},
		"id_token_signing_alg_values_supported": []string{"RS256"},
		"scopes_supported":                      []string{"openid", "profile"},
		"token_endpoint_auth_methods_supported": []string{"client_secret_post", "client_secret_basic"},
		"claims_supported":                      []string{"sub", "name", "preferred_username", "email", "picture"},
	})
}

func (s *server) handleJWKS(w http.ResponseWriter, _ *http.Request) {
	n := base64.RawURLEncoding.EncodeToString(s.key.N.Bytes())
	e := base64.RawURLEncoding.EncodeToString(big.NewInt(int64(s.key.E)).Bytes())
	writeJSON(w, map[string]any{
		"keys": []map[string]string{{
			"kty": "RSA", "use": "sig", "alg": "RS256", "kid": s.kid, "n": n, "e": e,
		}},
	})
}

func (s *server) handleAuthorize(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	if q.Get("client_id") != s.cfg.OIDCClientID {
		http.Error(w, "invalid client_id", http.StatusBadRequest)
		return
	}
	redirectURI := q.Get("redirect_uri")
	if _, ok := s.cfg.AllowedRedirects[redirectURI]; !ok {
		http.Error(w, "redirect_uri not allowed", http.StatusBadRequest)
		return
	}
	state, err := randomToken(24)
	if err != nil {
		http.Error(w, "state error", http.StatusInternalServerError)
		return
	}
	s.mu.Lock()
	s.pending[state] = pendingAuth{
		JenkinsRedirect: redirectURI,
		JenkinsState:    q.Get("state"),
		Nonce:           q.Get("nonce"),
		Expires:         time.Now().Add(10 * time.Minute),
	}
	s.mu.Unlock()

	login := "https://login.dingtalk.com/oauth2/auth?" + url.Values{
		"redirect_uri":  {s.cfg.DingTalkRedirectURL},
		"response_type": {"code"},
		"client_id":     {s.cfg.DingTalkClientID},
		"scope":         {"openid"},
		"prompt":        {"consent"},
		"state":         {state},
	}.Encode()
	http.Redirect(w, r, login, http.StatusFound)
}

func (s *server) handleDingTalkCallback(w http.ResponseWriter, r *http.Request) {
	state := r.URL.Query().Get("state")
	s.mu.Lock()
	pending, ok := s.pending[state]
	if ok {
		delete(s.pending, state)
	}
	s.mu.Unlock()
	if !ok || time.Now().After(pending.Expires) {
		http.Error(w, "invalid DingTalk login state", http.StatusBadRequest)
		return
	}
	code := r.URL.Query().Get("authCode")
	if code == "" {
		code = r.URL.Query().Get("code")
	}
	if code == "" {
		http.Error(w, "DingTalk authorization code is missing", http.StatusBadRequest)
		return
	}
	accessToken, err := s.exchangeCode(code)
	if err != nil {
		log.Printf("exchange code: %v", err)
		http.Error(w, "exchange DingTalk code failed", http.StatusInternalServerError)
		return
	}
	user, err := s.getUser(accessToken)
	if err != nil || user.ID == "" {
		log.Printf("get user: %v", err)
		http.Error(w, "load DingTalk user failed", http.StatusInternalServerError)
		return
	}
	oneTime, err := randomToken(24)
	if err != nil {
		http.Error(w, "code error", http.StatusInternalServerError)
		return
	}
	s.mu.Lock()
	s.codes[oneTime] = issuedCode{User: user, Nonce: pending.Nonce, Expires: time.Now().Add(5 * time.Minute)}
	s.mu.Unlock()

	u, err := url.Parse(pending.JenkinsRedirect)
	if err != nil {
		http.Error(w, "bad redirect", http.StatusInternalServerError)
		return
	}
	q := u.Query()
	q.Set("code", oneTime)
	if pending.JenkinsState != "" {
		q.Set("state", pending.JenkinsState)
	}
	u.RawQuery = q.Encode()
	http.Redirect(w, r, u.String(), http.StatusFound)
}

func (s *server) handleToken(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	_ = r.ParseForm()
	clientID, clientSecret := r.Form.Get("client_id"), r.Form.Get("client_secret")
	if clientID == "" || clientSecret == "" {
		if u, p, ok := r.BasicAuth(); ok {
			clientID, clientSecret = u, p
		}
	}
	if clientID != s.cfg.OIDCClientID || clientSecret != s.cfg.OIDCClientSecret {
		http.Error(w, "invalid client", http.StatusUnauthorized)
		return
	}
	code := r.Form.Get("code")
	s.mu.Lock()
	issued, ok := s.codes[code]
	if ok {
		delete(s.codes, code)
	}
	s.mu.Unlock()
	if !ok || time.Now().After(issued.Expires) {
		http.Error(w, "invalid code", http.StatusBadRequest)
		return
	}
	idToken, err := s.signIDToken(issued.User, issued.Nonce)
	if err != nil {
		http.Error(w, "sign id_token failed", http.StatusInternalServerError)
		return
	}
	access, _ := randomToken(24)
	s.mu.Lock()
	s.access[access] = issuedAccess{User: issued.User, Expires: time.Now().Add(time.Hour)}
	s.mu.Unlock()
	writeJSON(w, map[string]any{
		"access_token": access,
		"token_type":   "Bearer",
		"expires_in":   3600,
		"id_token":     idToken,
		"scope":        "openid profile",
	})
}

func (s *server) handleUserInfo(w http.ResponseWriter, r *http.Request) {
	auth := r.Header.Get("Authorization")
	if !strings.HasPrefix(auth, "Bearer ") {
		http.Error(w, "unauthorized", http.StatusUnauthorized)
		return
	}
	token := strings.TrimSpace(strings.TrimPrefix(auth, "Bearer "))
	s.mu.Lock()
	issued, ok := s.access[token]
	if ok && time.Now().After(issued.Expires) {
		delete(s.access, token)
		ok = false
	}
	s.mu.Unlock()
	if !ok {
		http.Error(w, "unauthorized", http.StatusUnauthorized)
		return
	}
	body := map[string]any{
		"sub":                issued.User.ID,
		"name":               issued.User.Name,
		"preferred_username": issued.User.ID,
		"email":              issued.User.Email,
		"email_verified":     true,
	}
	if issued.User.Avatar != "" {
		body["picture"] = issued.User.Avatar
	}
	writeJSON(w, body)
}

func (s *server) exchangeCode(code string) (string, error) {
	payload, _ := json.Marshal(map[string]string{
		"clientId":     s.cfg.DingTalkClientID,
		"clientSecret": s.cfg.DingTalkClientSecret,
		"code":         code,
		"grantType":    "authorization_code",
	})
	req, err := http.NewRequest(http.MethodPost, "https://api.dingtalk.com/v1.0/oauth2/userAccessToken", strings.NewReader(string(payload)))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("DingTalk token status %s: %s", resp.Status, truncate(body, 200))
	}
	var result struct {
		AccessToken string `json:"accessToken"`
	}
	if err = json.Unmarshal(body, &result); err != nil {
		return "", err
	}
	if result.AccessToken == "" {
		return "", fmt.Errorf("DingTalk returned no access token")
	}
	return result.AccessToken, nil
}

func (s *server) getUser(accessToken string) (dingUser, error) {
	req, err := http.NewRequest(http.MethodGet, "https://api.dingtalk.com/v1.0/contact/users/me", nil)
	if err != nil {
		return dingUser{}, err
	}
	req.Header.Set("x-acs-dingtalk-access-token", accessToken)
	resp, err := s.client.Do(req)
	if err != nil {
		return dingUser{}, err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return dingUser{}, fmt.Errorf("DingTalk user status %s: %s", resp.Status, truncate(body, 200))
	}
	var result struct {
		UnionID   string `json:"unionId"`
		Nick      string `json:"nick"`
		Name      string `json:"name"`
		Email     string `json:"email"`
		AvatarURL string `json:"avatarUrl"`
	}
	if err = json.Unmarshal(body, &result); err != nil {
		return dingUser{}, err
	}
	name := result.Nick
	if name == "" {
		name = result.Name
	}
	email := strings.TrimSpace(result.Email)
	avatar := strings.TrimSpace(result.AvatarURL)
	// users/me 的 email 常是个人邮箱；企业邮箱在通讯录详情 org_email。
	// 头像同样优先 users/me 的 avatarUrl，没有再取通讯录 avatar。
	if result.UnionID != "" && (email == "" || avatar == "") {
		orgEmail, orgAvatar, lookupErr := s.lookupOrgProfile(result.UnionID)
		if lookupErr != nil {
			log.Printf("lookup org profile for %s: %v", result.UnionID, lookupErr)
		} else {
			if email == "" {
				email = orgEmail
			}
			if avatar == "" {
				avatar = orgAvatar
			}
		}
	}
	if email == "" {
		return dingUser{}, fmt.Errorf("DingTalk user has no email (personal or org)")
	}
	if avatar != "" {
		s.rememberAvatar(email, avatar)
	} else {
		log.Printf("dingtalk user %s has no avatar", email)
	}
	return dingUser{ID: result.UnionID, Name: name, Email: email, Avatar: avatar}, nil
}

// lookupOrgProfile uses app credentials to read address-book email / org_email / avatar.
func (s *server) lookupOrgProfile(unionID string) (string, string, error) {
	token, err := s.appAccessToken()
	if err != nil {
		return "", "", err
	}
	userID, err := s.useridByUnionID(token, unionID)
	if err != nil {
		return "", "", err
	}
	payload, _ := json.Marshal(map[string]string{"userid": userID, "language": "zh_CN"})
	req, err := http.NewRequest(http.MethodPost, "https://oapi.dingtalk.com/topapi/v2/user/get?access_token="+url.QueryEscape(token), strings.NewReader(string(payload)))
	if err != nil {
		return "", "", err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", "", fmt.Errorf("user/get status %s: %s", resp.Status, truncate(body, 200))
	}
	var result struct {
		ErrCode int    `json:"errcode"`
		ErrMsg  string `json:"errmsg"`
		Result  struct {
			Email    string `json:"email"`
			OrgEmail string `json:"org_email"`
			Avatar   string `json:"avatar"`
		} `json:"result"`
	}
	if err = json.Unmarshal(body, &result); err != nil {
		return "", "", err
	}
	if result.ErrCode != 0 {
		return "", "", fmt.Errorf("user/get err %d: %s", result.ErrCode, result.ErrMsg)
	}
	email := strings.TrimSpace(result.Result.OrgEmail)
	if email == "" {
		email = strings.TrimSpace(result.Result.Email)
	}
	return email, strings.TrimSpace(result.Result.Avatar), nil
}

func (s *server) appAccessToken() (string, error) {
	u := "https://oapi.dingtalk.com/gettoken?appkey=" + url.QueryEscape(s.cfg.DingTalkClientID) +
		"&appsecret=" + url.QueryEscape(s.cfg.DingTalkClientSecret)
	resp, err := s.client.Get(u)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	var result struct {
		ErrCode     int    `json:"errcode"`
		ErrMsg      string `json:"errmsg"`
		AccessToken string `json:"access_token"`
	}
	if err = json.Unmarshal(body, &result); err != nil {
		return "", err
	}
	if result.ErrCode != 0 || result.AccessToken == "" {
		return "", fmt.Errorf("gettoken err %d: %s", result.ErrCode, result.ErrMsg)
	}
	return result.AccessToken, nil
}

func (s *server) useridByUnionID(appToken, unionID string) (string, error) {
	payload, _ := json.Marshal(map[string]string{"unionid": unionID})
	req, err := http.NewRequest(http.MethodPost, "https://oapi.dingtalk.com/topapi/user/getbyunionid?access_token="+url.QueryEscape(appToken), strings.NewReader(string(payload)))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	var result struct {
		ErrCode int    `json:"errcode"`
		ErrMsg  string `json:"errmsg"`
		Result  struct {
			UserID string `json:"userid"`
		} `json:"result"`
	}
	if err = json.Unmarshal(body, &result); err != nil {
		return "", err
	}
	if result.ErrCode != 0 || result.Result.UserID == "" {
		return "", fmt.Errorf("getbyunionid err %d: %s", result.ErrCode, result.ErrMsg)
	}
	return result.Result.UserID, nil
}

func (s *server) signIDToken(user dingUser, nonce string) (string, error) {
	now := time.Now()
	headerJSON, _ := json.Marshal(map[string]string{"alg": "RS256", "typ": "JWT", "kid": s.kid})
	header := base64.RawURLEncoding.EncodeToString(headerJSON)
	claims := map[string]any{
		"iss":                s.cfg.PublicURL,
		"sub":                user.ID,
		"aud":                s.cfg.OIDCClientID,
		"iat":                now.Unix(),
		"exp":                now.Add(time.Hour).Unix(),
		"name":               user.Name,
		"preferred_username": user.ID,
		"email":              user.Email,
		"email_verified":     true,
	}
	if user.Avatar != "" {
		claims["picture"] = user.Avatar
	}
	if nonce != "" {
		claims["nonce"] = nonce
	}
	payloadBytes, err := json.Marshal(claims)
	if err != nil {
		return "", err
	}
	payload := base64.RawURLEncoding.EncodeToString(payloadBytes)
	signingInput := header + "." + payload
	sum := sha256.Sum256([]byte(signingInput))
	sig, err := rsa.SignPKCS1v15(rand.Reader, s.key, crypto.SHA256, sum[:])
	if err != nil {
		return "", err
	}
	return signingInput + "." + base64.RawURLEncoding.EncodeToString(sig), nil
}

func emailHashes(email string) []string {
	exact := sha256.Sum256([]byte(email))
	norm := strings.ToLower(strings.TrimSpace(email))
	out := []string{hex.EncodeToString(exact[:])}
	if norm != email {
		sum := sha256.Sum256([]byte(norm))
		out = append(out, hex.EncodeToString(sum[:]))
	}
	return out
}

func validAvatarURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.Hostname() == "" {
		return false
	}
	host := strings.ToLower(u.Hostname())
	if host == "localhost" || strings.HasSuffix(host, ".local") {
		return false
	}
	if ip := net.ParseIP(host); ip != nil {
		if ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast() || ip.IsUnspecified() {
			return false
		}
	}
	return true
}

func (s *server) loadAvatars() {
	if s.cfg.AvatarStore == "" {
		return
	}
	b, err := os.ReadFile(s.cfg.AvatarStore)
	if err != nil {
		if !os.IsNotExist(err) {
			log.Printf("avatar store read: %v", err)
		}
		return
	}
	var urls map[string]string
	if err = json.Unmarshal(b, &urls); err != nil {
		log.Printf("avatar store parse: %v", err)
		return
	}
	s.mu.Lock()
	for k, v := range urls {
		if validAvatarURL(v) {
			s.avatarURLs[strings.ToLower(k)] = v
		}
	}
	n := len(s.avatarURLs)
	s.mu.Unlock()
	log.Printf("loaded %d avatar mappings from %s", n, s.cfg.AvatarStore)
}

func (s *server) rememberAvatar(email, avatarURL string) {
	if strings.TrimSpace(email) == "" || !validAvatarURL(avatarURL) {
		if avatarURL != "" {
			log.Printf("reject avatar url for %s", email)
		}
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	changed := false
	for _, h := range emailHashes(email) {
		if s.avatarURLs[h] != avatarURL {
			s.avatarURLs[h] = avatarURL
			delete(s.avatarCache, h)
			changed = true
		}
	}
	if changed {
		s.saveAvatarsLocked()
		log.Printf("stored avatar for %s", email)
	}
}

func (s *server) saveAvatarsLocked() {
	if s.cfg.AvatarStore == "" {
		return
	}
	dir := filepath.Dir(s.cfg.AvatarStore)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		log.Printf("avatar store mkdir: %v", err)
		return
	}
	b, err := json.MarshalIndent(s.avatarURLs, "", "  ")
	if err != nil {
		return
	}
	tmp := s.cfg.AvatarStore + ".tmp"
	if err = os.WriteFile(tmp, append(b, '\n'), 0o644); err != nil {
		log.Printf("avatar store write: %v", err)
		return
	}
	if err = os.Rename(tmp, s.cfg.AvatarStore); err != nil {
		log.Printf("avatar store rename: %v", err)
	}
}

func (s *server) handleAvatar(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	log.Printf("avatar request %s", r.URL.RequestURI())
	hash := strings.ToLower(strings.Trim(strings.TrimPrefix(r.URL.Path, "/avatar/"), "/"))
	if i := strings.IndexByte(hash, '.'); i >= 0 {
		hash = hash[:i]
	}
	if len(hash) != 64 && len(hash) != 32 {
		http.NotFound(w, r)
		return
	}
	for _, c := range hash {
		if (c < '0' || c > '9') && (c < 'a' || c > 'f') {
			http.NotFound(w, r)
			return
		}
	}
	s.mu.Lock()
	rawURL := s.avatarURLs[hash]
	cached, ok := s.avatarCache[hash]
	fresh := ok && time.Since(cached.fetched) < 6*time.Hour && len(cached.body) > 0
	if fresh {
		body, ctype := cached.body, cached.contentType
		s.mu.Unlock()
		writeImage(w, r, ctype, body)
		return
	}
	s.mu.Unlock()
	if rawURL == "" {
		// backfill 是另一个进程写的文件，运行中的进程要重新读。
		s.loadAvatars()
		s.mu.Lock()
		rawURL = s.avatarURLs[hash]
		s.mu.Unlock()
	}
	if rawURL == "" {
		http.NotFound(w, r)
		return
	}
	body, ctype, err := s.fetchAvatar(rawURL)
	if err != nil {
		log.Printf("fetch avatar %s: %v", hash[:8], err)
		s.mu.Lock()
		cached, ok = s.avatarCache[hash]
		s.mu.Unlock()
		if ok && len(cached.body) > 0 {
			writeImage(w, r, cached.contentType, cached.body)
			return
		}
		http.Error(w, "avatar upstream failed", http.StatusBadGateway)
		return
	}
	s.mu.Lock()
	s.avatarCache[hash] = cachedImage{body: body, contentType: ctype, fetched: time.Now()}
	s.mu.Unlock()
	writeImage(w, r, ctype, body)
}

func writeImage(w http.ResponseWriter, r *http.Request, contentType string, body []byte) {
	if contentType == "" {
		contentType = "image/jpeg"
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Cache-Control", "private, max-age=3600")
	if r.Method == http.MethodHead {
		w.Header().Set("Content-Length", fmt.Sprintf("%d", len(body)))
		return
	}
	_, _ = w.Write(body)
}

func (s *server) fetchAvatar(rawURL string) ([]byte, string, error) {
	if !validAvatarURL(rawURL) {
		return nil, "", fmt.Errorf("refusing avatar url")
	}
	req, err := http.NewRequest(http.MethodGet, rawURL, nil)
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("User-Agent", "jenkins-dingtalk-oidc-avatar")
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return nil, "", err
	}
	if resp.StatusCode != http.StatusOK {
		return nil, "", fmt.Errorf("status %s", resp.Status)
	}
	ctype := resp.Header.Get("Content-Type")
	if ctype == "" || !strings.HasPrefix(strings.ToLower(ctype), "image/") {
		return nil, "", fmt.Errorf("content-type %q", ctype)
	}
	if len(body) < 32 {
		return nil, "", fmt.Errorf("avatar body too small (%d)", len(body))
	}
	// Grafana 的 /avatar 处理固定回 image/jpeg，PNG 会被标错类型。统一转成 JPEG。
	if !strings.Contains(strings.ToLower(ctype), "jpeg") && !strings.Contains(strings.ToLower(ctype), "jpg") {
		img, _, err := image.Decode(bytes.NewReader(body))
		if err != nil {
			return nil, "", fmt.Errorf("decode avatar: %w", err)
		}
		var buf bytes.Buffer
		if err = jpeg.Encode(&buf, img, &jpeg.Options{Quality: 85}); err != nil {
			return nil, "", err
		}
		body, ctype = buf.Bytes(), "image/jpeg"
	}
	return body, ctype, nil
}

type backfillRow struct {
	UnionID string `json:"unionId"`
	Email   string `json:"email"`
}

func runBackfill(cfg config) {
	var rows []backfillRow
	if err := json.NewDecoder(os.Stdin).Decode(&rows); err != nil {
		log.Fatalf("backfill input: %v", err)
	}
	s := &server{
		cfg:        cfg,
		client:     &http.Client{Timeout: 15 * time.Second},
		avatarURLs: map[string]string{},
	}
	s.loadAvatars()
	okN := 0
	for _, row := range rows {
		if row.UnionID == "" || row.Email == "" {
			log.Printf("skip incomplete row email=%q", row.Email)
			continue
		}
		_, avatar, err := s.lookupOrgProfile(row.UnionID)
		if err != nil {
			log.Printf("backfill %s: %v", row.Email, err)
			continue
		}
		if avatar == "" {
			log.Printf("backfill %s: dingtalk returned no avatar", row.Email)
			continue
		}
		s.rememberAvatar(row.Email, avatar)
		okN++
		log.Printf("backfill %s: stored", row.Email)
	}
	log.Printf("backfill done %d/%d", okN, len(rows))
	if okN == 0 && len(rows) > 0 {
		os.Exit(1)
	}
}

func writeJSON(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(v)
}

func randomToken(n int) (string, error) {
	raw := make([]byte, n)
	if _, err := io.ReadFull(rand.Reader, raw); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(raw), nil
}

func truncate(b []byte, n int) string {
	if len(b) <= n {
		return string(b)
	}
	return string(b[:n])
}
