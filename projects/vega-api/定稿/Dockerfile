# vega-api 应用镜像（§0.1：多阶段，镜像内编译）
# Go 版本：改 ARG GO_IMAGE（开发维护）。goImageFromDockerfile=true 时流水线不覆盖。
# 编译层用 BUILDPLATFORM（worker 本机 arch）交叉编译到 TARGETARCH，避免 qemu 跑 arm golang。
# 用于 FROM 的 ARG 必须在对应 FROM 之前。发布标签由流水线打 <sha7>-<arch>，禁止 :latest。

ARG GO_IMAGE=golang:1.27.4
ARG RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-amd64

FROM --platform=$BUILDPLATFORM ${GO_IMAGE} AS builder

WORKDIR /src

ENV CGO_ENABLED=0 \
    GOOS=linux \
    GOPROXY=https://goproxy.cn,direct \
    GOFLAGS=-mod=readonly

COPY go.mod go.sum ./
RUN go mod download

COPY . .

ARG TARGETARCH
ARG GOARCH=${TARGETARCH}
ARG REVISION=unknown
RUN LDFLAGS="-s -w -X github.com/moyoung/api-go/internal/version.Revision=${REVISION}" \
 && go build -trimpath -buildvcs=false -ldflags="$LDFLAGS" -o /out/vega-api ./cmd/server \
 && go build -trimpath -buildvcs=false -ldflags="$LDFLAGS" -o /out/watch-face-feedback-cleaner ./cmd/watch-face-feedback-cleaner \
 && go build -trimpath -buildvcs=false -ldflags="$LDFLAGS" -o /out/loop ./cmd/loop

FROM ${RUNTIME_IMAGE}

ARG REVISION=unknown
LABEL org.opencontainers.image.revision=${REVISION}

WORKDIR /app
COPY --from=builder /out/vega-api /app/vega-api
COPY --from=builder /out/watch-face-feedback-cleaner /app/watch-face-feedback-cleaner
COPY --from=builder /out/loop /app/loop

ENTRYPOINT ["/app/vega-api"]
