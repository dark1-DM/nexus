#!/usr/bin/env bash
# Installs the DiscordSRV JAR that NexusDiscord compiles against into the local Maven repository.
# Use it when DiscordSRV's Maven repository (nexus.scarsz.me) can't be reached. The JAR comes from
# Modrinth and its SHA-512 is checked against the hash Modrinth publishes before it is installed.
set -euo pipefail
VERSION="${1:-1.30.5}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
META="$(curl -fsS "https://api.modrinth.com/v2/project/discordsrv/version")"
read -r URL SHA < <(python3 -c '
import json, sys
version = sys.argv[1]
for v in json.loads(sys.stdin.read()):
    if v["version_number"] == version:
        f = v["files"][0]
        print(f["url"], f["hashes"]["sha512"])
        break
else:
    sys.exit("DiscordSRV " + version + " not found on Modrinth")
' "$VERSION" <<<"$META")
curl -fsSL -o "$TMP/discordsrv.jar" "$URL"
echo "$SHA  $TMP/discordsrv.jar" | sha512sum -c -
mvn -q install:install-file -Dfile="$TMP/discordsrv.jar" -DgroupId=com.discordsrv -DartifactId=discordsrv \
    -Dversion="$VERSION" -Dpackaging=jar
echo "Installed com.discordsrv:discordsrv:$VERSION"
