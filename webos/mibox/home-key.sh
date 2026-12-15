#!/bin/sh
# LG Home button (set up in lginputhook): on the Mi Box's input, open Lumen Launcher; anywhere else, LG's Home.
DIR=/home/root/lumen-mibox
BOX=$(cat $DIR/box-ip 2>/dev/null || echo 192.168.0.30)
fg=$(luna-send -n 1 luna://com.webos.applicationManager/getForegroundAppInfo '{}' | grep -o '"appId": *"[^"]*"' | cut -d'"' -f4)
if [ "$fg" = "com.webos.app.hdmi1" ]; then
  node $DIR/adbsend.js "$BOX" $DIR/tvkey am start -a android.intent.action.MAIN -c android.intent.category.HOME -n com.harrythedingle.lumen.launcher/com.petrobot.hume.MainActivity >> /tmp/mibox-home.log 2>&1 || luna-send -n 1 luna://com.webos.applicationManager/launch '{"id":"com.webos.app.home"}' >/dev/null
else
  luna-send -n 1 luna://com.webos.applicationManager/launch '{"id":"com.webos.app.home"}' >/dev/null
fi
