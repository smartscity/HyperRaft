# Phase F：门禁、读取与复制窗口证据

本页只使用独立诊断，不能与无探针矩阵相减。按请求数加权 Mean；未平均分位数。存储 slot 类型分割各等待窗口，peer 占用和 owner 回调是重叠观察，不再相加。

| Wait intersection / ms | Original | Retained cache |
|---|---:|---:|
| admissionOutsideStorageSlots | 0.340 | 0.380 |
| admissionPostIoOwnerReturnOverlap | 0.372 | 0.344 |
| admissionStorageAPPEND | 1.481 | 2.008 |
| admissionStorageCOMMIT | 0.578 | 0.563 |
| admissionStorageREAD | 0.120 | 0.105 |
| admissionStorageUNKNOWN | 0.000 | 0.000 |
| admissionTotal | 2.519 | 3.057 |
| preSendOutsideStorageSlots | 2.621 | 4.479 |
| preSendPostIoOwnerReturnOverlap | 2.366 | 3.051 |
| preSendStorageAPPEND | 16.045 | 24.484 |
| preSendStorageCOMMIT | 1.633 | 2.194 |
| preSendStorageREAD | 1.116 | 1.318 |
| preSendStorageUNKNOWN | 0.000 | 0.001 |
| preSendTotal | 21.415 | 32.474 |

## 逐样本 peer 窗口与重传

| Runtime / round / position | Configured data window | Peer occupancy min–max | Tracked data flights | Protocol retries | Empty probe retries | Left / right censored | Mean entries / flight |
|---|---:|---|---:|---:|---:|---|---:|
| BASELINE / 1 / 1 | 1 | 40.20%–44.40% | 718 | 0 | 0 | 0 / 0 | 12.925 |
| CANDIDATE / 1 / 2 | 1 | 38.54%–42.20% | 603 | 0 | 0 | 0 / 0 | 17.104 |
| CANDIDATE / 1 / 5 | 1 | 39.65%–41.71% | 580 | 0 | 0 | 0 / 0 | 16.469 |
| BASELINE / 1 / 6 | 1 | 43.97%–47.99% | 791 | 0 | 0 | 0 / 0 | 11.021 |
| BASELINE / 2 / 1 | 1 | 39.46%–46.01% | 693 | 0 | 0 | 0 / 0 | 12.214 |
| CANDIDATE / 2 / 2 | 1 | 37.07%–41.75% | 605 | 0 | 0 | 0 / 0 | 16.988 |
| CANDIDATE / 2 / 5 | 1 | 37.75%–42.54% | 620 | 0 | 0 | 0 / 0 | 18.358 |
| BASELINE / 2 / 6 | 1 | 40.01%–44.37% | 715 | 0 | 0 | 0 / 0 | 12.710 |
| BASELINE / 3 / 1 | 1 | 35.61%–40.24% | 633 | 0 | 0 | 0 / 0 | 15.956 |
| CANDIDATE / 3 / 2 | 1 | 33.18%–36.46% | 482 | 0 | 0 | 0 / 0 | 24.282 |
| CANDIDATE / 3 / 5 | 1 | 31.60%–36.48% | 495 | 0 | 0 | 0 / 0 | 18.909 |
| BASELINE / 3 / 6 | 1 | 38.20%–41.64% | 635 | 0 | 0 | 0 / 0 | 13.861 |

这里的重传是 Raft 协议观测，不是压测端重跑。没有自动重试失败的测量样本。JRaft 原生配置允许 pipeline（上限 256），但本轮没有相同内部占用探针，不能将配置值当实际并发。

## 读取与 Apply 队列

| Runtime | Logical reads | Cache hits / segment calls | Read wall mean ms | Apply task queue mean ms | Entries / task | Storage monitor ≥1ms total ms | Cache monitor ≥1ms total ms | JVM GC pause total ms |
|---|---:|---|---:|---:|---:|---:|---:|---:|
| BASELINE | 27226 | 0 / 27226 | 0.969102 | 0.113893 | 59.706 | 20863.991 | 0.000 | 460.979 |
| CANDIDATE | 31295 | 31295 / 0 | 0.008696 | 0.297453 | 51.303 | 45.071 | 25.215 | 626.142 |

Apply task queue 是任务排队，不等于第 12 项的请求等待；短队列不能排除前序业务/读取占用。monitor 仅捕获 ≥1ms 的等待；GC 总量不能解释某条请求的全部尾延迟。JRaft 对应读取/锁探针为 N/A。
