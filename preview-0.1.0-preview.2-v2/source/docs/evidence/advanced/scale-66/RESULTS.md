# Complete scale results

Classification: **EXPERIMENTAL**. Source `66a878d622b3401c4c93c18f0a3b335443ccc3a2`; [executed run](https://github.com/CuriousFixes/testBranch/actions/runs/47413407900).

576 validated PASS rows: 288 timing and 288 separate resource trials. All rows report zero owned-container leaks. Three owner repetitions per group in one JVM; workers are threads. Values describe these synthetic Spring/Flyway workloads and serial infrastructure startup, not independent Maven forks or a general speedup.

## Timing

Mean ± sample standard deviation, seconds. These are not confidence intervals. Fresh includes infrastructure/baseline setup; warm excludes owner setup, warmup and final owner teardown. All worker cleanup still runs and owned-container absence is checked.

| Workers | Size | Mode | Sequential | Duplicated | Manual sharing | TestBranch |
|---:|---|---|---:|---:|---:|---:|
| 1 | SMALL | fresh | 7.546 ± 0.074 | 7.674 ± 0.163 | 7.576 ± 0.087 | 7.821 ± 0.201 |
| 1 | SMALL | warm | 1.066 ± 0.011 | 1.447 ± 0.031 | 1.445 ± 0.021 | 1.385 ± 0.005 |
| 1 | MEDIUM | fresh | 6.265 ± 0.140 | 6.315 ± 0.187 | 6.426 ± 0.325 | 6.611 ± 0.265 |
| 1 | MEDIUM | warm | 1.049 ± 0.014 | 1.445 ± 0.037 | 1.413 ± 0.006 | 1.420 ± 0.039 |
| 1 | LARGE | fresh | 8.353 ± 0.101 | 8.326 ± 0.181 | 8.297 ± 0.098 | 8.567 ± 0.145 |
| 1 | LARGE | warm | 1.818 ± 0.021 | 2.191 ± 0.011 | 2.160 ± 0.021 | 1.857 ± 0.025 |
| 2 | SMALL | fresh | 7.781 ± 0.638 | 12.014 ± 0.027 | 7.434 ± 0.192 | 8.253 ± 0.816 |
| 2 | SMALL | warm | 2.018 ± 0.094 | 2.227 ± 0.134 | 1.943 ± 0.048 | 2.175 ± 0.378 |
| 2 | MEDIUM | fresh | 6.648 ± 0.049 | 10.438 ± 0.199 | 6.268 ± 0.070 | 6.426 ± 0.082 |
| 2 | MEDIUM | warm | 1.959 ± 0.014 | 1.908 ± 0.031 | 1.876 ± 0.041 | 1.727 ± 0.009 |
| 2 | LARGE | fresh | 10.557 ± 0.235 | 15.664 ± 0.370 | 9.728 ± 0.153 | 9.696 ± 0.101 |
| 2 | LARGE | warm | 3.578 ± 0.063 | 3.591 ± 0.106 | 3.365 ± 0.065 | 2.628 ± 0.029 |
| 4 | SMALL | fresh | 10.477 ± 0.068 | 26.885 ± 0.180 | 9.604 ± 0.032 | 9.604 ± 0.085 |
| 4 | SMALL | warm | 4.079 ± 0.055 | 3.473 ± 0.045 | 3.489 ± 0.030 | 3.295 ± 0.023 |
| 4 | MEDIUM | fresh | 12.113 ± 1.022 | 35.762 ± 3.732 | 10.639 ± 0.456 | 13.562 ± 2.374 |
| 4 | MEDIUM | warm | 4.257 ± 0.091 | 5.997 ± 0.950 | 4.350 ± 0.245 | 4.404 ± 0.724 |
| 4 | LARGE | fresh | 14.156 ± 0.195 | 30.467 ± 0.366 | 12.033 ± 0.335 | 11.209 ± 0.454 |
| 4 | LARGE | warm | 6.776 ± 0.108 | 6.079 ± 0.075 | 5.633 ± 0.061 | 4.097 ± 0.039 |
| 8 | SMALL | fresh | 13.190 ± 0.058 | 47.147 ± 0.372 | 11.203 ± 0.362 | 11.176 ± 0.280 |
| 8 | SMALL | warm | 7.619 ± 0.076 | 6.266 ± 0.178 | 6.167 ± 0.007 | 5.844 ± 0.022 |
| 8 | MEDIUM | fresh | 14.918 ± 0.339 | 55.554 ± 2.869 | 14.218 ± 1.386 | 13.347 ± 0.114 |
| 8 | MEDIUM | warm | 8.198 ± 0.057 | 7.846 ± 0.871 | 8.003 ± 1.039 | 6.256 ± 0.168 |
| 8 | LARGE | fresh | 19.108 ± 0.431 | 58.114 ± 0.525 | 15.898 ± 0.346 | 13.990 ± 0.038 |
| 8 | LARGE | warm | 11.828 ± 0.050 | 10.859 ± 0.097 | 9.865 ± 0.144 | 7.394 ± 0.110 |

## Observed provider-container memory

Maximum MiB across three fresh and three warm resource trials. These point samples exclude controlling-JVM/daemon/Ryuk memory and unsampled cleanup peaks; they are not total host memory or true peaks.

| Workers | Size | Sequential | Duplicated | Manual sharing | TestBranch |
|---:|---|---:|---:|---:|---:|
| 1 | SMALL | 380.0 | 381.6 | 363.9 | 396.2 |
| 1 | MEDIUM | 383.3 | 390.5 | 382.5 | 390.2 |
| 1 | LARGE | 387.0 | 386.7 | 374.2 | 396.9 |
| 2 | SMALL | 395.1 | 754.2 | 384.2 | 393.6 |
| 2 | MEDIUM | 398.9 | 745.1 | 394.7 | 407.9 |
| 2 | LARGE | 408.4 | 765.4 | 422.3 | 431.9 |
| 4 | SMALL | 403.6 | 1500.9 | 418.1 | 430.8 |
| 4 | MEDIUM | 409.5 | 1496.0 | 431.0 | 443.0 |
| 4 | LARGE | 421.2 | 1513.4 | 447.8 | 458.1 |
| 8 | SMALL | 444.3 | 3024.6 | 471.7 | 495.2 |
| 8 | MEDIUM | 465.9 | 2992.4 | 497.1 | 495.5 |
| 8 | LARGE | 475.5 | 3062.0 | 505.7 | 539.6 |

## Data and reproduction

[Summary](summary.json) retains phase timing, JVM CPU, observed container CPU/memory and observer-overhead distributions (n/mean/SD/median/min/max). [Raw manifest](raw-manifest.json) hashes every archived CSV and environment file. Raw samples retain their original filenames so validation runs directly against this archive:

```powershell
python scripts/summarize-scale-matrix.py docs/evidence/advanced/scale-66/raw .audit/recomputed-scale.json --run 47413407900 --commit 66a878d622b3401c4c93c18f0a3b335443ccc3a2
python scripts/plot-scale-results.py .audit/recomputed-scale.json .audit/recomputed-plots
```

The second command needs the pinned optional plotting environment. Exported [timing](plots/timing.svg) and [memory](plots/memory.svg) SVGs are standalone. [Plot provenance](plots/plot-provenance.json) records tool/script/data identities. Re-rendering can change image metadata/IDs; hashes attest these retained artifacts, not bit-reproducibility of future renderings.

All cases used four-CPU Linux Docker engines with about 15.61 GiB; controlling JVM CPU count was two with a 768 MiB heap cap. Per-case image IDs, guards and environment values are retained beside CSVs. Images match across strategies inside each JVM, but security scans of different CI image IDs do not attest every benchmark image instance.

Fresh precedes warm; JIT/cache history is shared. Migration count, records and messages change together. Comparators provision servers/leases serially; manual sharing migrates each database rather than implementing template cloning. Complete minimal JDBC/Flyway contexts are synthetic; this is not a four-strategy external-app or actual-fork benchmark. Sixteen workers were not admitted by the unchanged 18 GiB planning bound. Failed earlier attempts remain documented in the main qualification report.
