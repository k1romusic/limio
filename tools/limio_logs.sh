#!/bin/bash
# Журнал пользовательских баг-логов LIMIO (присланных кнопкой «Отправить лог» с приставок друзей)
# Примеры:
#   ./tools/limio_logs.sh                       — список всех присланных логов (ОТКРЫТ / ИСПРАВЛЕН)
#   ./tools/limio_logs.sh show 1                — открыть полный лог тикета #LIM-001
#   ./tools/limio_logs.sh done 1 "Фикс в 1.9.3" — пометить тикет #LIM-001 как исправленный
#   ./tools/limio_logs.sh name tv-xxxx "Лёха"   — подписать имя друга для ID приставки

set -euo pipefail

CMD="${1:-list}"

case "$CMD" in
  list)
    RAW=$(ssh -o BatchMode=yes -o ConnectTimeout=8 k1ro-hosthatch "curl -sS http://127.0.0.1:8096/tickets")
    python3 - "$RAW" <<'PY'
import datetime, json, sys
data = json.loads(sys.argv[1])
aliases = data.get("aliases") or {}
tickets = data.get("tickets") or []

print("==========================================================================")
print(" 📩 LIMIO · Журнал присланных логов с приставок")
print("==========================================================================")
if aliases:
    named = ", ".join(f"{v} [{k}]" for k, v in aliases.items())
    print(f" Подписанные приставки: {named}")
    print("--------------------------------------------------------------------------")

if not tickets:
    print(" Пока ни одного лога не отправляли (список обращений пуст).")
else:
    for t in tickets:
        st = "🟢 ОТКРЫТ   " if t["status"] == "OPEN" else "✅ ИСПРАВЛЕН"
        dt = datetime.datetime.fromtimestamp(t["createdAt"]).strftime("%Y-%m-%d %H:%M")
        who = f"{t['deviceAlias']} ({t['model']})" if t["deviceAlias"] else f"{t['model']} [{t['deviceId']}]"
        print(f" #{t['ticketCode']} | {st} | {dt} | {who} | v{t['version']}")
        print(f"    Откуда : {t['sourcePlace']} ({t['screen']})" + (f" · Поток: {t['lastMedia']}" if t['lastMedia'] else ""))
        if t.get("highlights"):
            first_h = t["highlights"].splitlines()[0]
            print(f"    Зацепка: {first_h}")
        if t.get("resolutionNote"):
            print(f"    Решение: {t['resolutionNote']}")
        print("--------------------------------------------------------------------------")
print(" Команды: ./tools/limio_logs.sh show <номер> | done <номер> \"заметка\" | name <tv-id> \"Имя\"")
print("==========================================================================")
PY
    ;;

  show)
    TID="${2:?Укажи номер лога, например: ./tools/limio_logs.sh show 1}"
    RAW=$(ssh -o BatchMode=yes -o ConnectTimeout=8 k1ro-hosthatch "curl -sS http://127.0.0.1:8096/tickets/${TID}")
    python3 - "$RAW" <<'PY'
import json, sys
data = json.loads(sys.argv[1])
if not data.get("ok"):
    print(f"Лог не найден: {data}")
    sys.exit(1)
print(data.get("logText", ""))
PY
    ;;

  done|resolve|fix)
    TID="${2:?Укажи номер лога, например: ./tools/limio_logs.sh done 1}"
    NOTE="${3:-Исправлено}"
    PAYLOAD=$(python3 -c 'import json,sys; print(json.dumps({"status":"FIXED","note":sys.argv[1]}))' "$NOTE")
    ssh -o BatchMode=yes -o ConnectTimeout=8 k1ro-hosthatch "curl -sS -X POST http://127.0.0.1:8096/tickets/${TID}/resolve -d '$PAYLOAD'"
    echo ""
    ;;

  name|alias)
    DEVID="${2:?Укажи ID приставки (например tv-db623476)}"
    ALIAS="${3:?Укажи имя (например \"Приставка Лёхи\")}"
    PAYLOAD=$(python3 -c 'import json,sys; print(json.dumps({"deviceId":sys.argv[1],"alias":sys.argv[2]}))' "$DEVID" "$ALIAS")
    ssh -o BatchMode=yes -o ConnectTimeout=8 k1ro-hosthatch "curl -sS -X POST http://127.0.0.1:8096/devices/alias -d '$PAYLOAD'"
    echo ""
    ;;

  *)
    echo "Использование: $0 [list | show <id> | done <id> \"заметка\" | name <tv-id> \"Имя\"]"
    exit 1
    ;;
esac
