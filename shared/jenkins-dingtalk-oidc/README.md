# jenkins-dingtalk-oidc

把 **Alcor 同款钉钉 OAuth2** 包成 Jenkins `oic-auth` 能用的最小 OIDC。

复用 Alcor 的 `DINGTALK_ALCOR_CLIENT_ID` / `DINGTALK_ALCOR_CLIENT_SECRET`，  
**不要**改 Alcor 现有回调；在钉钉开放平台给同一应用**追加**一条回调：

```text
http://10.0.30.155:39323/dingtalk/callback
```

## 环境变量

| 变量 | 说明 |
|---|---|
| `DINGTALK_CLIENT_ID` | 与 Alcor 相同 AppKey |
| `DINGTALK_CLIENT_SECRET` | 与 Alcor 相同 AppSecret |
| `DINGTALK_REDIRECT_URL` | 默认 `http://10.0.30.155:39323/dingtalk/callback` |
| `PUBLIC_URL` | 默认 `http://10.0.30.155:39323` |
| `OIDC_CLIENT_ID` | 默认 `jenkins`（Jenkins 插件填这个） |
| `OIDC_CLIENT_SECRET` | Jenkins 插件填这个 |
| `ALLOWED_JENKINS_REDIRECTS` | 逗号分隔回调白名单；默认含 Jenkins + Grafana |

## Jenkins

1. 安装插件 `oic-auth`
2. Security Realm → Login with OpenID Connect
3. Well-known：`http://10.0.30.155:39323/.well-known/openid-configuration`
4. 打开 Escape Hatch（保留 admin）
5. 用户名字段：`preferred_username`（= 钉钉 unionId）
6. 授权策略保持 Project Matrix；`authenticated` 只 Overall/Read + 任务 Read

## Grafana（`http://10.0.30.155:3002/`）

配置写在 `/data/stacks/grafana/docker-compose.yaml`（`restart: unless-stopped`），中介白名单含：

`http://10.0.30.155:3002/login/generic_oauth`

- Generic OAuth → 同一中介；Client 暂与 Jenkins 共用 `jenkins` / `OIDC_CLIENT_SECRET`
- **保留**账号密码登录（`GF_AUTH_DISABLE_LOGIN_FORM=false`），admin 不丢
- 登录名字段：`preferred_username`（钉钉 unionId）
- 头像：Grafana 只按 `sha256(email)` 去拉 Gravatar，不读 OIDC `picture`。本服务在登录（以及 `backfill`）时把钉钉通讯录 `avatar` 记到 `AVATAR_STORE`，并在 `/avatar/{hash}` 代理图片。Grafana 需设置 `GF_SECURITY_GRAVATAR_URL=http://127.0.0.1:39323/avatar`。没有钉钉头像的账号会 404，Grafana 回退默认头像。
