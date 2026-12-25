#!/bin/bash
# Emülatörde Günlük'ü kurar, ekranları açar, yazı kutularına yazar, kaydeder;
# ekran görüntüsü, arayüz dökümü ve çökme kaydı toplar.
set -u
OUT=smoke-out; mkdir -p $OUT
adb root || true; sleep 4; adb wait-for-device
adb install -r -g app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee $OUT/install.txt
adb logcat -c
P=com.dragony.gunluk
log() { echo "$*" | tee -a $OUT/steps.txt; }
shot() { sleep "$2"; adb exec-out screencap -p > $OUT/$1.png; }
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb exec-out cat /sdcard/ui.xml > $OUT/ui.xml; }
# tap the center of the first node matching an attribute (resource-id or text)
tap_attr() {
  dump
  local b
  b=$(python3 - "$1" "$2" <<'PY'
import re,sys,xml.etree.ElementTree as ET
attr,val=sys.argv[1],sys.argv[2]
try:
    root=ET.parse('smoke-out/ui.xml').getroot()
except Exception:
    sys.exit(0)
for n in root.iter('node'):
    v=n.get(attr,'')
    if v==val or (attr=='text' and v.strip()==val):
        m=re.findall(r'\d+',n.get('bounds',''))
        if len(m)==4:
            x1,y1,x2,y2=map(int,m); print((x1+x2)//2,(y1+y2)//2); break
PY
)
  if [ -n "$b" ]; then adb shell input tap $b; log "tap $1=$2 at $b"; else log "NOT FOUND $1=$2"; fi
}
tap_id() { tap_attr resource-id "$P:id/$1"; }
tap_text() { tap_attr text "$1"; }
text_of() { dump; python3 - "$P:id/$1" <<'PY'
import sys,xml.etree.ElementTree as ET
r=ET.parse('smoke-out/ui.xml').getroot()
for n in r.iter('node'):
    if n.get('resource-id')==sys.argv[1]: print(repr(n.get('text'))); break
PY
}
hide_kb() { if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent 4; sleep 1; log "keyboard hidden"; fi; }
type_in() { tap_id "$1"; sleep 1; adb shell input text "$2"; sleep 1; log "typed into $1 -> $(text_of $1)"; }
swipe_up() { adb shell input swipe 160 560 160 120 300; }
swipe_down() { adb shell input swipe 160 120 160 560 300; }
# tap a fraction (fx, fy in 0..1) of the first node with this resource id (for drawn views)
tap_frac() {
  dump
  local b
  b=$(python3 - "$P:id/$1" "$2" "$3" <<'PY'
import re,sys,xml.etree.ElementTree as ET
try:
    root=ET.parse('smoke-out/ui.xml').getroot()
except Exception:
    sys.exit(0)
for n in root.iter('node'):
    if n.get('resource-id')==sys.argv[1]:
        x1,y1,x2,y2=map(int,re.findall(r'\d+',n.get('bounds')))
        print(int(x1+(x2-x1)*float(sys.argv[2])), int(y1+(y2-y1)*float(sys.argv[3]))); break
PY
)
  if [ -n "$b" ]; then adb shell input tap $b; log "tap $1 @ $2,$3 -> $b"; else log "NOT FOUND $1"; fi
}
has_text() { dump; if grep -q "$1" $OUT/ui.xml; then log "OK screen has: $1"; else log "MISSING on screen: $1"; fi; }
pin() { for d in $(echo "$1" | grep -o .); do tap_text "$d"; sleep 0.4; done; }


pass=0
TWO_AGO=$(date -d '2 days ago' +%Y-%m-%d)
for mode in no yes; do
  pass=$((pass+1))
  adb shell pm clear $P >> $OUT/steps.txt 2>&1
  adb shell pm grant $P android.permission.POST_NOTIFICATIONS 2>/dev/null
  if [ $mode = yes ]; then
    adb shell cmd locale set-app-locales $P --locales tr >> $OUT/steps.txt 2>&1
    T_WORK="💼  İş"; T_SPORT="🏃  Spor"; T_NEW="+  Yeni etiket"; T_REMIND="Her akşam hatırlat"; T_TIME="Hatırlatma saati"; T_LOCK="Uygulama kilidi"; T_TEST="Deneme bildirimi gönder"
  else
    T_WORK="💼  Work"; T_SPORT="🏃  Exercise"; T_NEW="+  New tag"; T_REMIND="Daily reminder"; T_TIME="Reminder time"; T_LOCK="App lock"; T_TEST="Send a test notification"
  fi
  adb shell cmd uimode night $mode; sleep 2
  adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1
  shot today-empty-$mode 5
  # quick pick "Good" (2nd face, best first) -> edit screen with the mood chosen
  tap_frac gnl_main_today_picker 0.3 0.4; sleep 3
  shot edit-new-$mode 1
  tap_text "$T_WORK"; tap_text "$T_SPORT"
  swipe_up; swipe_up; sleep 1
  type_in gnl_edit_note "Bugun guzel bir gundu, kosuya ciktim"
  hide_kb
  shot edit-typed-$mode 1
  swipe_down; swipe_down; sleep 1
  # time dialog: type 08:30
  tap_id gnl_edit_time_pill; shot time-dialog-$mode 2
  type_in gnl_edit_time_hour "08"
  type_in gnl_edit_time_minute "30"
  hide_kb; shot time-typed-$mode 1
  tap_id gnl_edit_time_save; sleep 1
  log "time pill: $(text_of gnl_edit_time_text)"
  # custom tag
  swipe_up; swipe_up; sleep 1
  tap_text "$T_NEW"; sleep 2; shot tag-dialog-$mode 1
  type_in gnl_edit_tag_input "Kahve"
  hide_kb; tap_id gnl_edit_tag_add; sleep 1
  has_text "Kahve"
  shot edit-tags-$mode 1
  # date dialog
  swipe_down; sleep 1
  tap_id gnl_edit_date_pill; shot date-dialog-$mode 2
  adb shell input keyevent 4; sleep 1
  tap_id gnl_edit_save; sleep 3
  shot today-one-$mode 2
  # an entry two days ago, mood "Bad"
  adb shell am start -W -n $P/.ui.EditActivity --es gnl_date $TWO_AGO --ei gnl_mood 2 >> $OUT/steps.txt 2>&1; sleep 3
  swipe_up; swipe_up; sleep 1
  type_in gnl_edit_note "Yorucu bir gun"
  hide_kb
  tap_id gnl_edit_save; sleep 3
  # and one for yesterday, "Great"
  adb shell am start -W -n $P/.ui.EditActivity --es gnl_date $(date -d yesterday +%Y-%m-%d) --ei gnl_mood 5 >> $OUT/steps.txt 2>&1; sleep 3
  tap_id gnl_edit_save; sleep 3
  shot today-list-$mode 2
  swipe_up; shot today-list2-$mode 2; swipe_down; swipe_down
  tap_id gnl_main_hint_close; sleep 1
  # unsaved changes dialog
  adb shell am start -W -n $P/.ui.EditActivity --ei gnl_mood 4 >> $OUT/steps.txt 2>&1; sleep 3
  swipe_up; swipe_up; sleep 1
  type_in gnl_edit_note "x"
  hide_kb
  adb shell input keyevent 4; sleep 2; shot discard-dialog-$mode 1
  tap_id gnl_edit_confirm_ok; sleep 2
  # open an entry, delete dialog
  swipe_up; sleep 1
  if [ $mode = yes ]; then tap_text "Kötü"; else tap_text "Bad"; fi
  sleep 3; shot edit-existing-$mode 1
  log "existing note: $(text_of gnl_edit_note)"
  tap_id gnl_edit_delete; shot delete-dialog-$mode 2
  tap_id gnl_edit_confirm_cancel; sleep 1; tap_id gnl_edit_close; sleep 2
  swipe_down; sleep 1
  # calendar + stats tabs
  tap_id gnl_main_tab_calendar; shot calendar-$mode 3
  swipe_up; shot calendar2-$mode 2; swipe_down
  tap_id gnl_main_cal_prev; shot calendar-prev-$mode 2
  tap_id gnl_main_tab_stats; shot stats-$mode 3
  swipe_up; shot stats2-$mode 2; swipe_up; shot stats3-$mode 2; swipe_up; shot stats4-$mode 2
  tap_id gnl_main_tab_today; sleep 1
  # settings
  tap_id gnl_main_today_settings; shot settings-$mode 4
  tap_text "$T_REMIND"; sleep 2; shot settings-remind-$mode 1
  tap_text "$T_TIME"; shot set-time-dialog-$mode 2
  type_in gnl_set_time_hour "20"
  hide_kb; tap_id gnl_set_time_save; sleep 1
  has_text "20:00"
  swipe_up; shot settings2-$mode 2; swipe_up; shot settings3-$mode 2; swipe_up; shot settings4-$mode 2
  if [ $mode = yes ]; then
    swipe_down; swipe_down; swipe_down; sleep 1
    swipe_up; sleep 1
    tap_text "$T_LOCK"; sleep 3
    dump; cp $OUT/ui.xml $OUT/lock-set1.xml
    pin 1234; sleep 1; pin 1234; sleep 2
    dump; cp $OUT/ui.xml $OUT/lock-after-set.xml
    adb shell input keyevent 4; sleep 1
    adb shell am force-stop $P; sleep 2
    adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1; sleep 4
    dump; cp $OUT/ui.xml $OUT/lock-screen.xml
    has_text "gnl_lock_keypad"
    pin 0000; sleep 1; dump; cp $OUT/ui.xml $OUT/lock-wrong.xml
    pin 1234; sleep 3
    has_text "gnl_main_tab_today"
  fi
  adb shell am force-stop $P; sleep 2
done
# Test notification in the shade (Turkish pass left the lock on: unlock first)
adb shell am start -W -n $P/.ui.MainActivity >> $OUT/steps.txt 2>&1; sleep 3
pin 1234; sleep 2
adb shell am start -W -n $P/.ui.SettingsActivity >> $OUT/steps.txt 2>&1; sleep 3
swipe_up; sleep 1; tap_text "Deneme bildirimi gönder"; sleep 2
adb shell cmd statusbar expand-notifications; shot notification 3
adb shell cmd statusbar collapse
adb logcat -d -b crash > $OUT/crash.txt
adb logcat -d '*:E' > $OUT/errors.txt
adb logcat -d > $OUT/full.txt
echo "--- crash buffer ---"; head -150 $OUT/crash.txt
grep -iE "gunluk|AndroidRuntime|FATAL" $OUT/full.txt | head -80
cat $OUT/steps.txt | grep -E "typed|pill|note|NOT FOUND|OK screen|MISSING|tap"
