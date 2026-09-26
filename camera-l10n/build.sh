#!/usr/bin/env bash
# Build and verify translated image sets. Laptop only; touches nothing on the car.
#   ./build.sh            -> en fr ar
#   ./build.sh en         -> one language
# Needs JDK 17+ (java) and Python 3 (py on Windows, python3 elsewhere). No third-party packages.
set -euo pipefail
cd "$(dirname "$0")"
PY=python3; command -v py >/dev/null 2>&1 && PY=py
langs=("$@"); [ ${#langs[@]} -eq 0 ] && langs=(en fr ar)
[ -d orig/avm_ss11_a2 ] && [ -f fonts/Inter-Regular.ttf ] || { echo "inputs missing: run ./fetch-inputs.sh (car connected)"; exit 1; }
for l in "${langs[@]}"; do
  java -Dfile.encoding=UTF-8 src/Gen.java "$l" .
  "$PY" src/verify.py "$l" . | tail -2
done
echo "review: out/contact-<lang>.png  (stock left, translated right)"
