#!/usr/bin/env bash
# FlowReader Android 环境变量
# 用法（每次新开终端先执行）：
#   source scripts/setup-android.sh
#   npm run tauri android dev      # 真机/模拟器调试
#   npm run tauri android build    # 打包 release APK

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/Android/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/26.3.11579264"
# 注意：Java 的 user.home 是 /root（getpwuid），不是 $HOME；
# 显式指定 GRADLE_USER_HOME，避免 Gradle 用 /root/.gradle。
# 两处都已预置 Gradle 9.9.2 发行版（见 M0-准备记录.md）。
export GRADLE_USER_HOME="$HOME/.gradle"
export PATH="$HOME/.cargo/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

# 本机上网走带认证的 egress 代理（见环境变量 https_proxy）。
# Java 不读代理环境变量，sdkmanager/Gradle 需显式传 JVM 参数；
# 用户名和密码从 $https_proxy 现取现用，不写死在脚本里。
export JAVA_TOOL_OPTIONS="-Dhttps.proxyHost=hatch-egress-proxy -Dhttps.proxyPort=3128 -Dhttp.proxyHost=hatch-egress-proxy -Dhttp.proxyPort=3128 -Dhttps.nonProxyHosts=localhost|127.0.0.1 -Dhttp.nonProxyHosts=localhost|127.0.0.1 -Djdk.http.auth.tunneling.disabledSchemes= -Djdk.http.auth.proxying.disabledSchemes="
if [ -n "${https_proxy:-}" ]; then
  _pu="${https_proxy#*://}"; _pu="${_pu%%:*}"
  _pp="${https_proxy#*://*:}"; _pp="${_pp%%@*}"
  export JAVA_TOOL_OPTIONS="$JAVA_TOOL_OPTIONS -Dhttps.proxyUser=$_pu -Dhttps.proxyPassword=$_pp -Dhttp.proxyUser=$_pu -Dhttp.proxyPassword=$_pp"
  unset _pu _pp
fi
