#!/bin/bash
# usage: publish.sh <versionCode> <versionName> "<что нового>"
# Builds both apps and puts them + updates/update.json into the repo. After commit + push,
# every installed app sees the new version (it reads update.json from the branch below).
set -e
CODE=$1; NAME=$2; NOTES=$3
HERE=$(cd "$(dirname "$0")" && pwd); REPO=$(dirname "$HERE"); K=/home/claude/kt
BRANCH=${BRANCH:-claude/project-thread-jec4wp}  # set BRANCH=main once main exists
RAW=https://raw.githubusercontent.com/antennashopru-web/kurer-app/$BRANCH/updates
VERSION_CODE=$CODE VERSION_NAME=$NAME $K/build.sh client  ru.kurer.client  "Курьер: заказ"  "#5B3DF5"
VERSION_CODE=$CODE VERSION_NAME=$NAME $K/build.sh courier ru.kurer.courier "Курьер: работа" "#C6F24E"
mkdir -p $REPO/updates
cp $K/build/client/out.apk  $REPO/updates/kurer-client.apk
cp $K/build/courier/out.apk $REPO/updates/kurer-courier.apk
python3 - "$CODE" "$NAME" "$NOTES" "$RAW" > $REPO/updates/update.json <<'PY'
import json, sys
code, name, notes, raw = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
d = {r: {"code": code, "name": name, "notes": notes, "url": f"{raw}/kurer-{r}.apk"} for r in ("client", "courier")}
if "/main/" in raw: d["update_url"] = raw + "/update.json"  # pin phones to the permanent home
print(json.dumps(d, ensure_ascii=False, indent=2))
PY
cat $REPO/updates/update.json
