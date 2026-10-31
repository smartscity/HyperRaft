"""Chinese presentation catalog for stage figures; measurement values stay untouched."""
import re
import xml.etree.ElementTree as ET

STAGE_ZH = {
    'Submission / admission queue': '请求提交 / 准入排队',
    'Accepted to business Apply': '日志接纳至业务 Apply 开始',
    'Business computation': '业务计算',
    'Immutable state installation': '不可变状态安装',
    'Applied result to observed completion': '状态安装至观察到完成',
    'Storage setup / queue': '存储准备 / 排队',
    'Leader synchronous log persistence': 'Leader 日志同步持久化',
    'First send to first successful ACK': '首次发送至首次成功 ACK',
    'Accepted to commit dispatch': '日志接纳至提交派发',
    'Commit storage queue': '提交元数据存储排队',
    'Commit metadata persistence': '提交元数据持久化',
    'Commit dispatch to business Apply': '提交派发至业务 Apply 开始',
}

TEXT_ZH = {
    **STAGE_ZH,
    'NET': '网络', 'DISK': '磁盘', 'HEAP': '堆内存', 'QUEUE': '队列', 'CPU': 'CPU',
    'Ordinary writes — follow the request through the machine': '普通写入：沿请求流程查看资源与耗时',
    'LEFT HyperRaft  |  RIGHT JRaft  ·  elapsed milliseconds  ·  same host / 3 replicas / client RPC excluded':
        '左侧 HyperRaft｜右侧 JRaft · 耗时单位：毫秒 · 同机三副本 · 不含客户端 RPC',
    'Instrumented diagnostic only. Resource involvement is shown; exclusive resource costs are not measured.':
        '带诊断的实测：颜色表示涉及的资源，尚未测出各资源的独占耗时。',
    'REJECTED COMPARISON: native signal dumps interfered. Values are observations, not a performance ranking.':
        '对比不被接受：原生信号转储干扰了计时。数值仅为观察结果，不能用于性能排名。',
    'Network': '网络传输', 'Disk / sync': '磁盘 / 同步落盘', 'Heap / copying': '堆内存 / 复制',
    'CPU work': 'CPU 工作', 'Queue / scheduling': '排队 / 调度', 'Tail / jitter': '尾延迟 / 抖动',
    'Colors identify resources. Dark bars compare means on one scale. Purple P99 is an observed tail, not a proven GC cause.':
        '颜色标识资源，深色条以同一比例尺对比平均耗时。紫色 P99 是实测尾部，不能直接归因为 GC。',
    '1  Ingress / admission and native batching': '1  请求进入 / 准入与原生攒批',
    '2  Consensus — accepted to native commit dispatch': '2  共识：日志接纳至原生提交派发',
    'Leader log storage': 'Leader 日志存储',
    'Setup / storage queue': '存储准备 / 排队',
    'Synchronous log append': '日志同步追加',
    'Replication / first ACK': '复制 / 首次成功 ACK',
    'Leader → loopback → Follower → ACK': 'Leader → 本机网络 → Follower → ACK',
    'Follower disk and pure wire time: not isolated': 'Follower 落盘与纯网络耗时尚未拆开',
    'Overlapping branches / native commit checks — do not sum': '分支可能重叠，经原生提交检查衔接；不可直接相加',
    '3  Commit dispatch → business Apply starts': '3  提交派发 → 业务 Apply 开始',
    'N/A — no separate commit-index file': '不适用：无独立提交索引文件',
    'N/A — no separate commit-index file publication': '不适用：无独立提交索引文件发布',
    '4a  Business computation': '4a  业务计算',
    'CPU + objects; wall time includes stalls': 'CPU 与对象处理；区间耗时包含停顿',
    '4b  Install immutable state': '4b  安装不可变状态',
    'Heap allocation / history copy + CPU': '堆内存分配 / 历史复制与 CPU 工作',
    '5  Applied result → driver observes completion': '5  状态安装 → 压测端观察到完成',
    'JVM / OS jitter can stretch multiple stages — it is not another additive step':
        'JVM / 系统抖动可能影响多个阶段，不是另一个可以相加的步骤',
    'OBSERVED: P50 / P99 distributions above. A large P99 locates a tail; it does not identify the cause.':
        '已观测：以上 P50 / P99 分布。高 P99 可定位长尾区间，但无法独立证明其原因。',
    'POSSIBLE INFLUENCES: GC / safepoints, runnable-thread delays, lock contention, I/O stalls and recording overhead.':
        '可能影响：GC / 安全点、可运行线程调度延迟、锁竞争、I/O 停顿及录制开销。',
    'ATTRIBUTION NOT MEASURED: no per-request proof of which pause caused which spike; no network / disk / RAM pie-chart split.':
        '归因尚未测量：未逐请求证明哪次停顿导致哪个尖峰，也未拆分网络 / 磁盘 / 内存的独占比例。',
    'CONFIRMED INTERFERENCE: JRaft signal-handler dump writes during both recordings. Corrected timed replacement: NOT_RUN.':
        '已证实干扰：JRaft 两次录制均发生信号处理线程转储写入。修正版计时尚未执行。',
    'INTERFERENCE GATE: asynchronous samples, signal-handler events and native dump files must be absent.':
        '干扰门禁：异步采样事件、信号处理线程事件及原生转储文件必须全部缺席。',
    'Schematic resource paths, not a packet trace. CPU/heap labels describe work; storage spans are method elapsed time, not pure device service time.':
        '图示为资源流程示意。CPU / 堆内存标签描述工作内容；存储区间是方法耗时，不等于纯设备服务时间。',
    'Main path means (1 + 2 + 3 + 4a + 4b + 5) add to total. Nested intervals and P50/P99 never add. N/A is not zero.':
        '主路径平均值（1 + 2 + 3 + 4a + 4b + 5）可相加为全程均值；嵌套区间及 P50/P99 不可相加。不适用不等于零。',
    'Normal writes — measured latency by position': '普通写入：各测量位置的耗时对照',
    'Same row = same named boundary. Orange = higher mean; blue = lower mean. Bars share one scale.':
        '同一行对应同名边界。橙色为较高均值，蓝色为较低均值，所有条形使用同一比例尺。',
    'OVERLAPPING DETAIL — already included above; do not add these durations':
        '重叠细节：已经包含在上方主路径中，请勿重复相加',
    'Rows 1–5 partition total mean. Rows 6–12 overlap. Percentiles never add. Instrumented hosted evidence only.':
        '第 1–5 行构成全程均值，第 6–12 行存在重叠。分位数不可相加。本图仅为托管环境的诊断证据。',
}


def metric_zh(value):
    return value.replace('mean ', '平均 ').replace(' ms', ' 毫秒')


def translate_text(value):
    """Fail closed when a new figure label has not been translated."""
    if value in TEXT_ZH:
        return TEXT_ZH[value]
    if ' — WHOLE REQUEST' in value:
        return metric_zh(value.replace(' — WHOLE REQUEST', ' — 全程耗时'))
    if re.fullmatch(r'[\d,]+ complete requests', value):
        return value.replace(' complete requests', ' 个完整请求')
    if value.startswith('Coverage: '):
        return value.replace('Coverage: ', '覆盖：').replace(' successful requests', ' 个成功请求')
    if value.startswith('Accepted → Apply (2 + 3): '):
        return metric_zh(value.replace('Accepted → Apply (2 + 3): ', '接纳 → Apply（2 + 3）：'))
    if value.startswith(('mean ', 'P50 ', 'P99 ')):
        return metric_zh(value.replace(' · includes software / locks', ' · 包含软件与锁开销'))
    match = re.fullmatch(r'(\d+\. )(.+)', value)
    if match and match[2] in STAGE_ZH:
        return match[1] + STAGE_ZH[match[2]]
    raise ValueError(f'untranslated figure label: {value}')


def translate_svg(source, destination):
    ET.register_namespace('', 'http://www.w3.org/2000/svg')
    root = ET.parse(source).getroot()
    for element in root.iter():
        if element.tag.endswith('}text'):
            element.text = translate_text(element.text or '')
        elif element.tag.endswith('}style') and element.text:
            element.text = element.text.replace('Arial,sans-serif',
                "'PingFang SC','Noto Sans CJK SC','Microsoft YaHei',Arial,sans-serif")
    ET.ElementTree(root).write(destination, encoding='unicode')
