#!/usr/bin/env bash
# Privacy scan of the app's own source: no code that talks to the network.
# (The build-time permission gate already makes Android block all sockets;
# this catches network code early, with the file and line.)
# Opening a link in the browser (Intent.ACTION_VIEW + Uri) is fine: the
# browser fetches it, not the app.
# Run from the repository root: .github/audit/scan-sources.sh
set -uo pipefail
cd "$(dirname "$0")/../.."
status=0

scan() { # description, regex, paths...
    local what=$1 pattern=$2
    shift 2
    local hits
    hits=$(grep -rnE --include='*.java' --include='*.kt' --include='*.rs' \
        --include='*.c' --include='*.cpp' --include='*.h' "$pattern" "$@" 2>/dev/null)
    if [ -n "$hits" ]; then
        echo "::error::$what"
        echo "$hits"
        status=1
    fi
}

java_src=(app/src)
rust_src=(src llm/src build.rs)

scan "Network code in Java/Kotlin (java.net, javax.net, OkHttp, WebView, DownloadManager)" \
    'java\.net\.(URL|URLConnection|HttpURLConnection|HttpsURLConnection|Socket|ServerSocket|DatagramSocket|InetAddress)\b|javax\.net\.|okhttp|android\.webkit\.WebView|android\.net\.http\.|DownloadManager' \
    "${java_src[@]}"
scan "Network code in Rust/native (std::net, sockets)" \
    'std::net\b|TcpStream|TcpListener|UdpSocket|libc::(socket|connect|getaddrinfo)\b' \
    "${rust_src[@]}"

if [ $status -eq 0 ]; then
    echo "No network code found in the app's sources."
fi
exit $status
