#!/bin/sh
# Magic Remote mic button (set up in lginputhook). On the Mi Box's input: in Lumen, Search listens (lumen://listen; Ask AI
# if it's open); anywhere else on the Mi Box, the LG listens and Lumen Launcher's search opens with what was said.
# Anywhere else on the TV: LG's own voice control.
DIR=/home/root/lumen-mibox
BOX=$(cat $DIR/box-ip 2>/dev/null || echo 192.168.0.30)
box() { node $DIR/adbsend.js "$BOX" $DIR/tvkey "$@"; }

fg=$(luna-send -n 1 luna://com.webos.applicationManager/getForegroundAppInfo '{}' | grep -o '"appId": *"[^"]*"' | cut -d'"' -f4)
if [ "$fg" != "com.webos.app.hdmi1" ]; then
  luna-send -n 1 luna://com.webos.service.voiceconductor/system/recognizeIntentByVoice '{"runVoiceUi":true}' >/dev/null
  exit
fi

top=$(box 'dumpsys activity activities | grep -m1 topResumedActivity')
case "$top" in
  *com.harrythedingle.lumen.tv/*)
    box am start -a android.intent.action.VIEW -d lumen://listen >/dev/null ;;
  *)
    said=$(curl -s -N http://127.0.0.1:7171/listen | grep '"event":"result"' | tail -1 | sed 's/.*"text":"\(.*\)"}$/\1/')
    [ -z "$said" ] && exit
    q=$(printf %s "$said" | sed "s/'/'\\\\''/g")
    box "am start -n com.harrythedingle.lumen.launcher/com.petrobot.hume.MainActivity --es panel search --es q '$q'" >/dev/null ;;
esac
