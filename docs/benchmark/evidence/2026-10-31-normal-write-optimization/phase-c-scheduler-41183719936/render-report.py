import pathlib,json,sys
repo=pathlib.Path(__file__).resolve().parents[5];sys.path.insert(0,str(repo/'scripts/benchmark'))
from normal_write_report import render_figure,render_waterfall,render_markdown
from normal_stage_analysis import STAGES
from normal_stage_locale import STAGE_ZH
run='41183719936';s=json.loads(pathlib.Path(__file__).with_name('comparison.json').read_text())
out=repo/'docs/benchmark/analysis/2026-10-31-normal-write-optimization'
assert s['status']=='COMPLETE' and len(s['cases'])==18
for lang in ['zh-CN','en']:
 zh=lang=='zh-CN'
 for kind,render in [('stages',render_figure),('waterfall',render_waterfall)]:
  p=out/f'phase-c-scheduler-{kind}.{lang}.svg';render(s,p,lang)
  txt=p.read_text().replace('原始 HyperRaft','缓存基线 HyperRaft').replace('缓存候选 HyperRaft','调度候选 HyperRaft').replace('Original HyperRaft','Cache baseline HyperRaft').replace('Cache candidate HyperRaft','Scheduler candidate HyperRaft').replace('Phase B','Phase C').replace('缓存候选','调度候选').replace('原始','缓存基线').replace('Original','Cache baseline').replace('仅一项缓存优化','仅一项调度优化').replace('one cache change','one scheduling change')
  txt=txt.replace('普通写入：十二位置实测对照','Phase C 调度试验已回滚：十二位置对照').replace('Normal writes: twelve measured positions','Phase C trial reverted: twelve measured positions').replace('保留所有长尾；固定在途与增长历史仍需 Phase F 控制实验。','否决原因：三轮全程改善不一致，P99.9 退化；全部长尾保留。').replace('All tails retained; fixed inflight and growing history still require Phase F controls.','Trial rejected: inconsistent round outcomes and worse P99.9. All tails retained.')
  p.write_text(txt)
 p=out/f'phase-c-scheduler-data.{lang}.md';render_markdown(s,p,run,lang)
 p.write_text(p.read_text().replace('Phase B','Phase C').replace('原始 HyperRaft','缓存基线 HyperRaft').replace('缓存候选 HyperRaft','调度候选 HyperRaft').replace('Original HyperRaft','Cache baseline HyperRaft').replace('Cache candidate HyperRaft','Scheduler candidate HyperRaft').replace('phase-b-stages.','phase-c-scheduler-stages.'))
print('Rendered bilingual stage/waterfall/data artifacts')
