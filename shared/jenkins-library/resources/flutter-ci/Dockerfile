# Flutter Android CI 基础镜像（amd64，供 worker-01~05 容器化构建与测试共用）。
# 包含 OpenJDK 17、Android SDK/NDK/build-tools、Flutter SDK、Ruby 3.x + Fastlane。
# 构建与推送请使用同目录 build-base.sh（只加新标签，不覆盖旧标签）。
ARG BASE_IMAGE=docker.m.daocloud.io/library/ubuntu:24.04
FROM ${BASE_IMAGE}

ARG FLUTTER_VERSION=3.41.8
ARG ANDROID_CMDLINE_TOOLS_URL=https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    FLUTTER_ROOT=/opt/flutter \
    PUB_CACHE=/cache/pub \
    GRADLE_USER_HOME=/cache/gradle \
    PATH="/opt/flutter/bin:/opt/flutter/bin/cache/dart-sdk/bin:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}"

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        git \
        unzip \
        xz-utils \
        zip \
        libglu1-mesa \
        openjdk-17-jdk-headless \
        ruby \
        ruby-dev \
        build-essential \
        libffi-dev \
        libyaml-dev \
        zlib1g-dev \
        pkg-config \
        libssl-dev \
        bash \
        procps \
    && rm -rf /var/lib/apt/lists/*

# 安装 Bundler 与 Fastlane（与业务仓 Gemfile 对齐 ~> 2.228）
RUN gem install bundler --no-document \
    && gem install fastlane -v '~> 2.228' --no-document

# 安装 Android SDK Command-line Tools、Platform、Build-Tools 与 NDK
RUN mkdir -p /opt/android-sdk/cmdline-tools \
    && curl -fsSL "${ANDROID_CMDLINE_TOOLS_URL}" -o /tmp/cmdline-tools.zip \
    && unzip -q /tmp/cmdline-tools.zip -d /tmp/cmdline-tools-unpack \
    && mv /tmp/cmdline-tools-unpack/cmdline-tools /opt/android-sdk/cmdline-tools/latest \
    && rm -rf /tmp/cmdline-tools.zip /tmp/cmdline-tools-unpack \
    && yes | sdkmanager --licenses >/dev/null \
    && sdkmanager --install \
        "platform-tools" \
        "platforms;android-35" \
        "platforms;android-36" \
        "build-tools;35.0.0" \
        "build-tools;36.0.0" \
        "ndk;28.2.13676358" \
        "cmake;3.22.1" \
    && sdkmanager --list_installed

# 安装 Flutter SDK 并预缓存 Android 工具链
RUN curl -fsSL "https://storage.googleapis.com/flutter_infra_release/releases/stable/linux/flutter_linux_${FLUTTER_VERSION}-stable.tar.xz" -o /tmp/flutter.tar.xz \
    && tar -xf /tmp/flutter.tar.xz -C /opt \
    && rm -f /tmp/flutter.tar.xz \
    && git config --system --add safe.directory '*' \
    && flutter config --no-analytics \
    && dart --disable-analytics \
    && flutter precache --android \
    && flutter doctor -v

# 保证非 root UID 挂载或写入缓存目录时可用
RUN mkdir -p /cache/pub /cache/gradle \
    && chmod -R a+rX /opt/flutter /opt/android-sdk \
    && chmod -R 1777 /cache

WORKDIR /src
