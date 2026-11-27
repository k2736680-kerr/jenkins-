# 仓内多阶段（特殊依赖：wire）。worker 无外网，FROM 必须走广州仓。
# 流水线传入：GO_IMAGE / RUNTIME_IMAGE / GOARCH / REVISION（见 goImageBuild）。
# 注意：用于 FROM 的 ARG 必须写在对应 FROM 之前（全局），写在上一 stage 里下一 FROM 读不到。
ARG GO_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/golang:1.26.10-alpine
ARG RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-amd64
FROM ${GO_IMAGE} AS builder

WORKDIR /app

ENV GOPROXY=https://goproxy.cn,direct \
    GO111MODULE=on \
    CGO_ENABLED=0 \
    TZ=Asia/Shanghai

RUN apk add --no-cache git make ca-certificates tzdata

COPY go.mod go.sum ./
RUN go mod download

RUN go install github.com/google/wire/cmd/wire@v0.7.0

COPY . .

RUN cd cmd/server && wire && cd ../..

ARG GOARCH=amd64
RUN CGO_ENABLED=0 GOOS=linux GOARCH=${GOARCH} go build \
    -ldflags="-w -s" \
    -o server \
    ./cmd/server

FROM ${RUNTIME_IMAGE}

ARG REVISION=unknown
LABEL org.opencontainers.image.revision=${REVISION}

# go-runtime 已有 CA / 时区；curl 便于容器内排查
RUN apk add --no-cache curl

ENV TZ=Asia/Shanghai
WORKDIR /app

# Bake repo static/ + data/（push-content）。宿主机只挂 config.yaml + admob。
# data/*.mmdb 被 gitignore；缺省时 geoip.auto_update 启动下载。
COPY --from=builder /app/server .
COPY --from=builder /app/static ./static
COPY --from=builder /app/data ./data
RUN mkdir -p /app/logs

# 进程听 config server.port（默认 8082）；EXPOSE 不改绑定
EXPOSE 8082
CMD ["./server"]
