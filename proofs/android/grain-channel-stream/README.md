# Exact CPU channel-streamed grain proof

Two host probes. Compile against the exact product checkout's native engine
sources as in tools/parity/run_engine_parity.sh using C++17, -pthread, and
-O2 or shipping (-O3 -ffast-math -fno-finite-math-only). No extra image or log
fixtures are required. The bundled film profiles come from that checkout.

* curves-proof parity <.../assets/spektra/profiles>: direct staged vs
  channel-streamed, interpolation edges and actual stocks, both aliases.
  Run with SPK_NUM_THREADS=1 and 4.
* curves-proof bench <profile.json> staged|stream <w> <h> 0|1:
  alternate routes and compare output hash, CPU and process peak RSS.
* render-proof <.../assets/spektra> <output.bin>: complete six photograph
  renders, including three real banded renders. Compare two builds holding
  all dependency objects fixed, replacing only runtime/stages/filming.cpp
  from product predecessor 16451143 versus the new exact CPU integration.
  The direct model and interpolation objects are the new ones in both
  builds. Compare resulting float dumps with cmp and sha256sum. Preserve
  all images locally, not in QA.
