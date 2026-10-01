# Election：Term、Vote 与异步持久化

**归属：**Core 决策，ReplicaAgent 调度，StorageAgent 持久化。依据：[Election Flow](../flows/05-Election-Flow.md)、[Raft](../../docs/09-Raft-Protocol.md)。PreVote 是选举阶段，不新增公开 Role；Role 仍为 LEADER/FOLLOWER/CANDIDATE/LEARNER。

## 1. 方法与在途状态

| 方法/状态 | Owner | 作用 |
|---|---|---|
| `onElectionTimeout(now, decision)` | ConsensusEngine | 判断资格、生成下一阶段 |
| `onPreVoteResponse(NodeId, PreVoteResult, Election)` | ConsensusEngine | 去重、任期与轮次匹配、计算 quorum |
| `onVoteRequest(Vote, VoteDecision)` | ConsensusEngine | 日志新旧、投票资格、同任期一票 |
| `onVoteResponse(NodeId, VoteResult, Election)` | ConsensusEngine | 仅统计有效 voter 的本轮票 |
| `Election` | Core，ReplicaAgent 独占 | electionId、phase、当前/拟议 term、voter bitmap、deadline |
| `HardState` | Core 逻辑值，Storage 持久化 | currentTerm 与 votedFor 的原子版本 |

## 2. 发起流程

```text
on timeout:
  if not protocolActive or local replica is not an eligible voter: return
  if installing snapshot or awaiting an unresolved hard-state durability: defer
  if valid leader contact still covers election deadline: return
  begin PRE_VOTE round for currentTerm + 1
  include self pre-vote only if eligible
  send Request<PreVote> with one electionId/phase, but a distinct Header.requestId per peer

on sufficient matching pre-votes:
  if round, membership or role changed: abandon round
  nextTerm = currentTerm + 1
  currentTerm = nextTerm; votedFor = self; role = CANDIDATE
  fence old leadership/read epochs immediately
  reserve hard-state work and response credit
  persist HardState(nextTerm, self)

on matching hard-state durable completion:
  if this election was superseded: do not emit old Request<Vote>
  send Request<Vote>(nextTerm, self, lastLogIndex, lastLogTerm, electionId)
  count the durable self-vote; collect matching peer votes

on valid election quorum:
  role = LEADER
  initialize peer matchIndex conservatively and nextIndex from local lastIndex + 1
  begin fresh leadership epoch; discard previous leader-local replication facts
  send immediate Request<Replication> heartbeat; append a current-term NO_OP
  allow LINEARIZABLE reads only after a current-term entry is committed
```

随机化超时来自 Runtime 的可注入时钟/随机源，仅作用于协议调度；不是业务状态机的时间/随机 API。单 voter Group 同样要持久化 self-vote、NO_OP，并按本地 durability 推进。

## 3. 投票接收流程

```text
candidateLogFresh =
  request.lastLogTerm > local.lastLogTerm OR
  (request.lastLogTerm == local.lastLogTerm AND request.lastLogIndex >= local.lastLogIndex)

reject if request.term < currentTerm
if request.term > currentTerm:
  step down / invalidate old authority immediately
  stage HardState(request.term, noVote)

grant only if:
  local member may vote under effective membership
  candidate is eligible under the selected membership protocol
  candidateLogFresh
  votedFor is empty OR already equals candidate

if grant changes term/vote:
  persist the combined HardState before positive Response<VoteResult>
else:
  a repeated identical vote may reply after confirming its stored generation is durable
```

不对任何网络包重置 election timeout：仅有效当前 Leader 联系、被准予的正式投票等规定事件重置。未通过检查的 Vote/PreVote 不能无限抑制选举。

## 4. PreVote 特殊规则

PreVote 的 prospective term 不作为普通 RPC 的更高 currentTerm 处理，否则预选举本身会扰动集群。PreVote 不修改 durable term/votedFor，也不因为收到请求就续租。响应分离 responderCurrentTerm 与 proposedTerm；真正观察到更高已生效任期时才按协议退位。`Header.requestId` 关联一个 peer 尝试，`Election.electionId` 关联本次跨多个 peer 的选举；phase、term、成员配置代次一并校验。MVP0 跳过 PreVote，但 Vote 使用相同 electionId 规则。

LLD 不引入 Leader Lease。为降低已有 Leader 存活时无意义选举，PreVote 可拒绝本地仍有有效 Leader 联系时的请求；该超时判断只影响活性，不取代正式票的安全校验。TimeoutNow 的受控转移路径见 [07](07-Membership-Transfer-Algorithm.md)。

## 5. 中断及失败表

| 事件 | 处理 |
|---|---|
| Vote 持久化失败 | 隔离受影响 Group，不能发 positive vote |
| 预选举/正式选举超时 | 清理本轮有界状态，重新随机退避，不永久等待 |
| 相同 term 的有效 Leader Replication | Candidate 回到 Follower；不清除本任期 durable vote |
| 更高 term 的正式消息 | 立即失去旧 authority，持久化新 HardState；旧 completion 仅释放资源 |
| Joint membership | 自投票与 peer votes 分别贡献到 old/new 两套多数派 |
| 选举中配置变更 | 失效本轮 quorum 上下文，按最新有效配置重新开始 |
| Learner | 可复制、可报告 term；不得发起/贡献 election vote |

## 6. 必须对应的测试

`ELECT-01` self-vote force 前不能发 Request<Vote>；`ELECT-02` crash 后不出现同任期双投；`ELECT-03` 旧 round 回复不计票；`ELECT-04` PreVote 不提升 durable term；`ELECT-05` Joint 的 union 多数派不等于双多数派；`ELECT-06` higher-term completion 乱序不能恢复旧 Leader；`ELECT-07` 单 voter 与无 quorum 分别验证进展/安全。
