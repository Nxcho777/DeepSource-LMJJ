#!/usr/bin/env bash
set -euo pipefail

sdk_dir="${1:?Indica el directorio para los SDK de Robolectric}"
mkdir -p -- "$sdk_dir"

partial=''
trap 'if [[ -n "$partial" ]]; then rm -f -- "$partial"; fi' EXIT

fetch_sdk() {
    local version="$1" expected="$2" jar origin url status actual
    jar="android-all-instrumented-$version.jar"
    if [[ -f "$sdk_dir/$jar" ]]; then
        actual="$(sha512sum -- "$sdk_dir/$jar")"
        actual="${actual%% *}"
        if [[ "$actual" == "$expected" ]]; then
            printf 'SDK existente: SHA-512 verificado para %s\n' "$jar"
            return 0
        fi
        printf 'Error: SHA-512 incorrecto para SDK existente %s.\n' "$jar" >&2
        return 1
    fi

    partial="$(mktemp "$sdk_dir/.$jar.XXXXXX")"

    for origin in https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2 https://repo1.maven.org/maven2; do
        url="$origin/org/robolectric/android-all-instrumented/$version/$jar"
        printf 'Descargando %s desde %s\n' "$jar" "$url"
        if curl --disable --fail --silent --show-error --location \
            --proto '=https' --proto-redir '=https' \
            --connect-timeout 10 --max-time 60 --retry 5 --retry-max-time 180 \
            --output "$partial" --write-out 'HTTP %{http_code}, %{size_download} bytes\n' "$url"; then
            actual="$(sha512sum -- "$partial")"
            actual="${actual%% *}"
            if [[ "$actual" != "$expected" ]]; then
                printf 'Error: SHA-512 incorrecto para %s desde %s (esperado %s, recibido %s).\n' \
                    "$jar" "$url" "$expected" "$actual" >&2
                return 1
            fi
            mv -f -- "$partial" "$sdk_dir/$jar"
            partial=''
            printf 'SHA-512 verificado para %s\n' "$jar"
            return 0
        else
            status=$?
            printf 'Error: curl terminó con código %s al descargar %s desde %s.\n' \
                "$status" "$jar" "$url" >&2
        fi
    done
    printf 'Error: se agotaron los intentos de descarga para %s.\n' "$jar" >&2
    return 1
}

# Robolectric 4.14.1 usa estos dos JAR preinstrumentados (API 28 y 35).
fetch_sdk '9-robolectric-4913185-2-i7' \
    '24687b9ea919eb20f5e27e47274f2aa711e98eb332d4769d34044a3b4952a71393831d0a3f61ba726dc8fe220673a76138c11a0716f304999e5b029146fe88eb'
fetch_sdk '15-robolectric-12650502-i7' \
    '87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7'
