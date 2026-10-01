# Transport and Aeron Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_transport_send_total` | Counter | frames sent/result |
| `hyperraft_transport_receive_total` | Counter | frames received/result |
| `hyperraft_transport_bytes_total` | Counter | bytes by direction |
| `hyperraft_transport_backpressure_total` | Counter | Aeron backpressure |
| `hyperraft_transport_reconnect_total` | Counter | reconnect results |
| `hyperraft_peer_disconnect_total` | Counter | disconnects |

Aeron native counters may be bridged, but HyperRaft does not blindly duplicate every driver counter.
