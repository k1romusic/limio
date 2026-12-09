#!/bin/bash
# Просмотр живой статистики приставок, версий и пойманных багов LIMIO с сервера k1ro-hosthatch
set -euo pipefail

RAW_JSON=$(ssh -o BatchMode=yes -o ConnectTimeout=8 k1ro-hosthatch "curl -sS http://127.0.0.1:8096/stats")

python3 - "$RAW_JSON" <<'PY'
import datetime, json, sys

data = json.loads(sys.argv[1])
print("==================================================================")
print(" 📺 LIMIO · Статистика приставок и пойманных багов (24/7 VPS)")
print("==================================================================")
print(f" Активных ТВ-устройств : {data.get('activeDevicesCount', 0)}")
print(f" Всего сессий          : {data.get('totalSessions', 0)}")
print(f" Сессий без вылетов    : {data.get('crashFreeSessionsPct', 100.0)}%")
print(f" Зафиксировано вылетов : {data.get('totalCrashes', 0)}")
print("------------------------------------------------------------------")

devices = data.get("devices") or []
if devices:
    print(" Устройства:")
    for d in devices[:15]:
        ts = datetime.datetime.fromtimestamp(d["lastSeenEpoch"]).strftime("%Y-%m-%d %H:%M")
        print(f"  • [{d['deviceId']}] {d['model']} ({d['soc']}, SDK {d['sdk']}, {d['abi']}) | v{d['version']} | {d['display']} | сессий: {d['sessions']}, крашей: {d['crashes']} | был: {ts}")
else:
    print(" Устройства: пока нет подключений.")

print("------------------------------------------------------------------")
sigs = data.get("topErrorSignatures") or []
if sigs:
    print(" Пойманные баги и ошибки:")
    for s in sigs[:15]:
        ts = datetime.datetime.fromtimestamp(s["lastSeenEpoch"]).strftime("%Y-%m-%d %H:%M")
        print(f"  • [{s['type']}] x{s['occurrences']} (v{s['version']} · {s['area']} · {ts}): {s['summary']}")
else:
    print(" Пойманные баги и ошибки: 0 (всё работает чисто!)")
print("==================================================================")
PY
