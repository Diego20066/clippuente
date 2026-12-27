#!/bin/bash
# Cliente Java del teléfono contra el servidor C# del PC, por red real (localhost).
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
dotnet build pc/Pruebas -c Release -v q -o "$tmp/pc"
J=android/app/src/main/java/ec/clippuente
javac -encoding UTF-8 -d "$tmp/java" $J/Canal.java $J/Vinculo.java pruebas/PruebaCanal.java
dotnet "$tmp/pc/ClipPuente.Pruebas.dll" 0 > "$tmp/salida" < /dev/null &
servidor=$!
trap 'kill $servidor 2>/dev/null || true' EXIT
for _ in $(seq 50); do grep -q CLIPPUENTE1 "$tmp/salida" && break; sleep 0.2; done
java -cp "$tmp/java" ec.clippuente.PruebaCanal eco "$(grep -m1 CLIPPUENTE1 "$tmp/salida" | tr -d '\r')"
