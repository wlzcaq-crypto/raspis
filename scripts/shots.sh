#!/usr/bin/env bash
# Скриншоты интерфейса на эмуляторе (запускается из .github/workflows/screenshots.yml)
set -x
P=ru.raspis.app
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $P android.permission.POST_NOTIFICATIONS || true
adb shell appwidget grantbind --package $P --user 0 || true
adb shell settings put global hide_error_dialogs 1 || true
adb shell wm dismiss-keyguard || true
sleep 30  # даём эмулятору успокоиться после загрузки
mkdir -p shots
shot() {
  sleep "${2:-4}"
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
  sleep 1
  adb exec-out screencap -p > "shots/$1.png"
}
# -S: каждый раз холодный старт, чтобы параметры точно применились
# 0x10008000 = NEW_TASK | CLEAR_TASK: всегда свежая задача
start() { adb shell am start -S -W -f 0x10008000 -n $P/.debug.DemoActivity --es now 2026-12-14T10:50:00 "$@"; }

# прогрев: первый холодный запуск на эмуляторе долгий
start --es mode app; sleep 20

for theme in light dark; do
  if [ "$theme" = dark ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  sleep 2
  adb shell am force-stop $P
  start --es mode app;                                              shot "${theme}_1_schedule" 10
  start --es mode app --es open_tab hw;                             shot "${theme}_2_homework"
  start --es mode app --es open_date 2026-12-14 --ei open_lesson 5; shot "${theme}_3_lesson"
  start --es mode app --es open_tab grades;                         shot "${theme}_3b_grades"
  start --es mode app --es open_tab diary;                          shot "${theme}_1b_diary"
  start --es mode app --es guide 1;                                 shot "${theme}_0_guide"
  start --es mode app --es open_tab settings;                       shot "${theme}_4_settings"
  start --es mode app --es open_tab editor;                         shot "${theme}_5_editor"
  start --es mode widgets1;                                         shot "${theme}_6_widgets" 25
  start --es mode widgets2;                                         shot "${theme}_7_widgets_big" 25
done
adb logcat -d -t 400 '*:E' > shots/logcat_errors.txt || true
ls -la shots
