#!/usr/bin/env bash
# Every check a build must pass before it may be released. GitHub runs it for each push and before
# each release; run it on your own PC before pushing:
#
#   DB_HOST=127.0.0.1 DB_PORT=3306 DB_USER=... DB_PASSWORD=... DB_NAME=medstore_test tools/check.sh
#
# The database must be a throw-away one whose name ends in "_test": the tests write to it.
# Needs JDK 17+, Maven (MVN=... if it is not on PATH) and curl.
#
#   1. all modules carry the same version
#   2. everything builds and every test passes, none skipped
#   3. the desktop's remote classes match the server
#   4. the desktop app holds this build's server ("This PC only" mode)
#   5. the server starts on that database, a login works, and every main list answers quickly and small
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "CHECK FAILED: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

case "${DB_NAME:-}" in *_test) ;; *) fail "set DB_NAME to a throw-away database whose name ends in _test" ;; esac
[ -n "${DB_HOST:-}" ] || fail "set DB_HOST (and DB_PORT, DB_USER, DB_PASSWORD)"
export DB_SSL_MODE="${DB_SSL_MODE:-DISABLED}"
JAVA=java; JAR=jar
[ -n "${JAVA_HOME:-}" ] && { JAVA="$JAVA_HOME/bin/java"; JAR="$JAVA_HOME/bin/jar"; }

step "1. Versions"
VERSION=$(sed -n 's#^    <version>\(.*\)</version>#\1#p' pom.xml | head -1 | tr -d '\r')
for p in common server desktop launcher; do
  grep -q "<version>$VERSION</version>" "$p/pom.xml" || fail "$p/pom.xml is not at version $VERSION"
done
echo "$VERSION"

step "2. Build and all tests"
"${MVN:-mvn}" -B ${MVN_ARGS:-} clean package
TESTS=0
for r in */target/surefire-reports/TEST-*.xml; do
  # reads bills with the Windows app's own OCR files; the Release workflow runs it on Windows
  case "$r" in *PaddleOcrTest.xml) [ "${OS:-}" = Windows_NT ] || continue ;; esac
  head=$(grep -m1 '<testsuite ' "$r")
  skipped=$(sed -n 's/.* skipped="\([0-9]*\)".*/\1/p' <<<"$head"); n=$(sed -n 's/.* tests="\([0-9]*\)".*/\1/p' <<<"$head")
  [ "${skipped:-0}" = 0 ] || fail "$skipped tests were skipped in $r (is the database reachable?)"
  TESTS=$((TESTS + ${n:-0}))
done
[ "$TESTS" -gt 400 ] || fail "only $TESTS tests ran"
echo "$TESTS tests passed, none skipped"

step "3. Desktop remote classes match the server"
stubs() { cat desktop/src/main/java/com/medstore/dao/*.java desktop/src/main/java/com/medstore/service/*.java | tr -d '\r' | cksum; }
BEFORE=$(stubs)
"$JAVA" -cp server/target/medstore-server.jar tools/GenerateDesktopStubs.java > /dev/null
[ "$BEFORE" = "$(stubs)" ] || fail "server classes changed: the desktop classes were regenerated now, build and commit them"
echo "ok"

step "4. Desktop app holds this build's server"
WANT=$(wc -c < server/target/medstore-server.jar | tr -d ' ')
HAVE=$("$JAR" tvf desktop/target/medstore-desktop.jar | awk '$NF == "local-server/medstore-server.jar" {print $1}')
[ "$WANT" = "$HAVE" ] || fail "built-in server is '${HAVE:-missing}', expected $WANT bytes"
echo "ok ($HAVE bytes)"

step "5. Server start and main lists"
WORK=$(mktemp -d); PORT="${CHECK_PORT:-18099}"; URL="http://127.0.0.1:$PORT"
LOG="$WORK/server.log"
native() { if command -v cygpath > /dev/null; then cygpath -w "$1"; else echo "$1"; fi; }
curl -s -m 2 -o /dev/null "$URL/api/health" && fail "port $PORT is in use (set CHECK_PORT)"
PORT="$PORT" BIND_HOST=127.0.0.1 MAIN_BRANCH=BR001 ADMIN_INITIAL_PASSWORD=Check-12345 \
  JWT_SECRET=check-only-secret-check-only-secret-check-only-secret-1234 \
  RELEASES_DIR="$(native "$WORK")" BILL_SCANS_DIR="$(native "$WORK")" \
  "$JAVA" -Xmx512m -jar server/target/medstore-server.jar > "$LOG" 2>&1 &
SERVER=$!
trap 'kill $SERVER 2>/dev/null || true' EXIT
for _ in $(seq 90); do
  curl -s -m 2 -o /dev/null "$URL/api/health" && break
  kill -0 $SERVER 2>/dev/null || { tail -40 "$LOG"; fail "the server stopped while starting"; }
  sleep 1
done
TOKEN=$(curl -s -m 10 -H 'Content-Type: application/json' -d '{"userId":"ADMIN","password":"Check-12345"}' \
        "$URL/api/auth/login" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
[ -n "$TOKEN" ] || { tail -40 "$LOG"; fail "the first login did not work"; }

# operation, arguments, most KB it may send, text the answer must contain
call() {
  local out="$WORK/out.json" r status size secs
  r=$(curl -s -m 20 -o "$(native "$out")" -w '%{http_code} %{size_download} %{time_total}' -H "Authorization: Bearer $TOKEN" \
      -H 'Content-Type: application/json' -d "{\"args\":[$2]}" "$URL/api/rpc/$1")
  read -r status size secs <<<"$r"
  [ "$status" = 200 ] || { head -c 500 "$out"; fail "$1 answered $status"; }
  [ "$size" -le $(($3 * 1024)) ] || fail "$1 sent $size bytes (limit $3 KB): a screen would load too much"
  awk "BEGIN{exit !($secs < 5)}" || fail "$1 took $secs s"
  [ -z "${4:-}" ] || grep -q "$4" "$out" || fail "$1: '$4' is missing from the answer"
  printf '  %-36s %8s bytes  %s s\n' "$1" "$size" "$secs"
}
call MedicineDAO/findPage          '{"limit":100,"withCounts":true}' 150 '"total"'
call MedicineDAO/findPage          '{"limit":100,"text":"brufen","status":"ALL"}' 150 'BRUFEN'
call MedicineDAO/findPage          '{"limit":100,"sort":"company","descending":true,"offset":5000}' 150 '"id"'
call MedicineDAO/search            '"pan"' 100 '"id"'
call MedicineDAO/searchFiltered    '"","",0' 150 '"id"'
call MedicineDAO/findNames         '' 1000 '"name"'
call MedicineDAO/findLowStock      '' 500
call MedicineSupplierDAO/search    '"",200' 100 '"id"'
call CompanyDAO/findAllNames       '' 50
call SupplierDAO/findAll           '' 100 '"id"'
call PurchaseDAO/findAll           '' 500
call HospitalInvoiceDAO/findAll    '' 500
call SaleReturnDAO/findAll         '' 500
call SupplierReturnDAO/findAll     '' 500
call SmartOrderService/loadAllOrders '' 500
call ReportsDAO/getDashboardSummary '' 50
call SettingsDAO/getAll            '' 100
! grep -a ' ERROR ' "$LOG" || fail "the server logged errors"

echo; echo "ALL CHECKS PASSED for $VERSION"
