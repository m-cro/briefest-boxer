#!/usr/bin/env bash
set -euo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
release_version="${BRIEFEST_BOXER_VERSION:-$(tr -d '[:space:]' < "$root_dir/VERSION")}"
release_dir="$root_dir/releases/$release_version"
gradle_bin="${GRADLE_BIN:-gradle}"
gradle_user_home_path="${BRIEFEST_BOXER_GRADLE_USER_HOME:-}"
discover_java_home() {
    local version="$1"
    local configured="${2:-}"
    local candidate=""
    local actual_version=""
    java_home_matches_version() {
        local home="$1"
        local expected_version="$2"
        [[ -x "$home/bin/java" ]] || return 1
        actual_version="$("$home/bin/java" -version 2>&1 | sed -nE 's/.*version "([^"]+)".*/\1/p' | head -n 1)"
        if [[ "$expected_version" == 8 ]]; then
            [[ "$actual_version" == 1.8.* || "$actual_version" == 8.* ]]
        else
            [[ "$actual_version" == "$expected_version".* || "$actual_version" == "$expected_version"+* ]]
        fi
    }
    if [[ -n "$configured" ]]; then
        if java_home_matches_version "$configured" "$version"; then
            printf '%s' "$configured"
        fi
        return
    fi
    case "$version" in
        8) candidate="${JAVA_HOME_8_X64:-${JAVA_HOME_8_AARCH64:-}}" ;;
        17) candidate="${JAVA_HOME_17_X64:-${JAVA_HOME_17_AARCH64:-}}" ;;
        21) candidate="${JAVA_HOME_21_X64:-${JAVA_HOME_21_AARCH64:-}}" ;;
        25) candidate="${JAVA_HOME_25_X64:-${JAVA_HOME_25_AARCH64:-}}" ;;
    esac
    if [[ -n "$candidate" ]] && java_home_matches_version "$candidate" "$version"; then
        printf '%s' "$candidate"
        return
    fi
    if [[ -x /usr/libexec/java_home ]]; then
        candidate="$(/usr/libexec/java_home -v "$version" 2>/dev/null || true)"
        if java_home_matches_version "$candidate" "$version"; then
            printf '%s' "$candidate"
            return
        fi
    fi
    for candidate in \
            "/opt/homebrew/opt/openjdk@$version/libexec/openjdk.jdk/Contents/Home" \
            "/usr/local/opt/openjdk@$version/libexec/openjdk.jdk/Contents/Home"; do
        if java_home_matches_version "$candidate" "$version"; then
            printf '%s' "$candidate"
            return
        fi
    done
}
java21_home_path="$(discover_java_home 21 "${BRIEFEST_BOXER_JAVA21_HOME:-}")"
java17_home_path="$(discover_java_home 17 "${BRIEFEST_BOXER_JAVA17_HOME:-}")"
java8_home_path="$(discover_java_home 8 "${BRIEFEST_BOXER_JAVA8_HOME:-}")"
java25_home_path="$(discover_java_home 25 "${BRIEFEST_BOXER_JAVA25_HOME:-}")"
for required_runtime in "8:$java8_home_path" "17:$java17_home_path" "21:$java21_home_path" "25:$java25_home_path"; do
    runtime_version="${required_runtime%%:*}"
    runtime_home="${required_runtime#*:}"
    if [[ -z "$runtime_home" ]]; then
        printf 'Java %s is required to build the supported release matrix. Set BRIEFEST_BOXER_JAVA%s_HOME.\n' \
            "$runtime_version" "$runtime_version" >&2
        exit 1
    fi
done
gradle_args=(--no-daemon)
if [[ -n "$gradle_user_home_path" ]]; then
    gradle_args+=(--gradle-user-home "$gradle_user_home_path")
fi
# releases/ is build output and not tracked, so a fresh checkout has no such folder.
mkdir -p "$root_dir/releases"
stage_dir="$(mktemp -d "$root_dir/releases/.${release_version}.XXXXXX")"
trap 'rm -rf "$stage_dir"' EXIT HUP INT TERM

for project_dir in "$root_dir"/versions/*/fabric "$root_dir"/versions/*/forge; do
    [[ -d "$project_dir" ]] || continue
    minecraft_version="${project_dir#"$root_dir"/versions/}"
    minecraft_version="${minecraft_version%%/*}"
    case "$minecraft_version" in
        1.21.8|1.21.10|1.21.11|1.20.2|1.20.4|1.20.6|1.21.3|1.21.4|1.21.5)
            printf 'Skipping removed Minecraft target %s\n' "$minecraft_version"
            continue
            ;;
    esac
    printf '\nBuilding %s\n' "${project_dir#"$root_dir"/}"
    project_gradle_bin="$gradle_bin"
    if [[ -x "$project_dir/gradlew" ]]; then
        project_gradle_bin="$project_dir/gradlew"
    fi
    project_java_home="$java21_home_path"
    project_gradle_args=("${gradle_args[@]}")
    if [[ "$project_dir" == */26.2/* ]]; then
        project_java_home="$java25_home_path"
    elif [[ "$project_dir" == */1.8.9/forge || "$project_dir" == */1.9.4/forge ]]; then
        project_java_home="$java8_home_path"
        project_gradle_args+=("-Dorg.gradle.jvmargs=-Xmx4G -XX:-UseGCOverheadLimit")
    elif [[ "$project_dir" == */1.7.10/forge || "$project_dir" == */1.12.2/forge \
            || "$project_dir" == */1.16.5/forge || "$project_dir" == */1.20.1/forge ]]; then
        project_java_home="$java17_home_path"
    elif [[ "$project_dir" == */1.21.1/forge ]]; then
        project_java_home="$java21_home_path"
    fi
    if [[ -n "$project_java_home" ]]; then
        BRIEFEST_BOXER_JAVA8_HOME="$java8_home_path" BRIEFEST_BOXER_JAVA17_HOME="$java17_home_path" JAVA_HOME="$project_java_home" "$project_gradle_bin" "${project_gradle_args[@]}" -p "$project_dir" -Pmod_version="$release_version" clean build --console=plain
    else
        BRIEFEST_BOXER_JAVA8_HOME="$java8_home_path" BRIEFEST_BOXER_JAVA17_HOME="$java17_home_path" "$project_gradle_bin" "${project_gradle_args[@]}" -p "$project_dir" -Pmod_version="$release_version" clean build --console=plain
    fi

    loader="${project_dir##*/}"
    jar_file="$(find "$project_dir/build/libs" -maxdepth 1 -type f -name "briefest-boxer-${minecraft_version}-${loader}-*.jar" ! -name '*-sources.jar' ! -name '*-dev.jar' -print -quit)"
    if [[ -z "$jar_file" ]]; then
        printf 'No distributable jar found for %s\n' "$project_dir" >&2
        exit 1
    fi
    cp "$jar_file" "$stage_dir/"
done

if ! compgen -G "$stage_dir/*.jar" >/dev/null; then
    printf 'No release jars were built\n' >&2
    exit 1
fi

mkdir -p "$release_dir"
rm -f "$release_dir"/*.jar "$release_dir/SHA256SUMS"
cp "$stage_dir"/*.jar "$release_dir/"
(cd "$release_dir" && shasum -a 256 ./*.jar > SHA256SUMS)
printf '\nRelease jars and checksums written to %s\n' "$release_dir"
