# Grain scratch lifetime host proof

This is a host-only reproducibility probe with synthetic numerical
densities; no images are included. Compile against the current engine
dependency objects and replace only model/grain.cpp's object with the
baseline (parent 0a1b4ad) or the optimized source. Use the two flags
from tools/parity/run_engine_parity.sh: O2 and
`-O3 -ffast-math -fno-finite-math-only`, C++17/pthreads. The changed
translation unit was rebuilt in each leg; all other dependency objects
were byte-identical across the corresponding old/new invocation.

Run each:
```
SPK_NUM_THREADS=1 ./probe parity /tmp/output-1.bin
SPK_NUM_THREADS=4 ./probe parity /tmp/output-4.bin
cmp /tmp/old.bin /tmp/new.bin
SPK_NUM_THREADS=4 ./probe bench simple 2040 1536 1
SPK_NUM_THREADS=4 ./probe bench layered 4080 3072 1
```
Benchmark reports stage elapsed wall, process CPU time and Linux
getrusage process peak RSS, including input/output and runtime.
Alternate order; do not infer Android device fps or energy from the
host. The 40-case proof includes exact and fast RNG, alias and distinct
simple output, multiple subdraws, fixed seeds, blur and microstructure,
band sample windows, and invalid particle geometry with special float
values.
