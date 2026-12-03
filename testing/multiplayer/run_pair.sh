#!/usr/bin/env bash
# Runs the host and the guest together, optionally with the guest's connection lagged, and keeps both reports.
# Usage: bash run_pair.sh <label> [one-way lag ms] [jitter ms]
set -u
cd "$(dirname "$0")"
label=${1:-direct}
lag=${2:-0}
jitter=${3:-0}
props=()
if [ "$lag" != "0" ]; then props=(-Plag="$lag" -Pjitter="$jitter"); fi
rm -f run/host/mp-report.txt run/guest/mp-report.txt run/mp-ready run/mp-phase run/mp-done
./gradlew.bat runHost --offline -q "${props[@]}" > "mp-$label-host.log" 2>&1 &
host=$!
until [ -f run/mp-ready ] || ! kill -0 $host 2>/dev/null; do sleep 2; done
./gradlew.bat runGuest --offline -q "${props[@]}" > "mp-$label-guest.log" 2>&1
wait $host
rm -rf "results/$label"; mkdir -p "results/$label"
cp run/host/mp-report.txt "results/$label/host-report.txt" 2>/dev/null
cp run/guest/mp-report.txt "results/$label/guest-report.txt" 2>/dev/null
grep -h "MP_RESULT" "results/$label/"*.txt
