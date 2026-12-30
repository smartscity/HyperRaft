from pathlib import Path
import hashlib,json
import zipfile
jar=Path('baseline/jraft-core-1.4.1.jar')
facts={
'core.Replicator':["long getNextSendIndex();","RaftOptions.getMaxReplicatorInflightMsgs","29: if_icmple","BallotBox.commitAt:"],
'core.BallotBox':["Ballot.isGranted:","260: putfield","Field lastCommittedIndex:J","295: invokeinterface","FSMCaller.onCommitted:"],
'core.NodeImpl$LeaderStableClosure':["BallotBox.commitAt:"],
'entity.Ballot':["boolean isGranted();","Field quorum:I","Field oldQuorum:I"],
'storage.impl.RocksDBLogStorage':["RaftOptions.isSync:","WriteOptions.setSync:"],
'storage.impl.LocalRaftMetaStorage':["RaftOptions.isSyncMeta:","setTermAndVotedFor("],
'core.FSMCallerImpl':["void doCommitted(","doApplyTasks:","LogManager.setAppliedId:"],
}
with zipfile.ZipFile(jar)as z:
 table={}
 for k,terms in facts.items():
    raw=Path('parity/'+k+'.txt').read_text()
    assert all(t in raw for t in terms)
    if k=='core.BallotBox':
        branch=raw.split('public boolean commitAt(')[1].split('Exception table:')[0]
        assert branch.index('Ballot.isGranted:')<branch.index('Field lastCommittedIndex:J')<branch.index('FSMCaller.onCommitted:')
        assert not any(s in branch for s in ['force:','FileChannel','RocksDB','saveMeta','writeBatch'])
    table[k]={'signals':terms,'class':hashlib.sha256(z.read('com/alipay/sofa/jraft/'+k.replace('.','/')+'.class')).hexdigest()}
 table['jar']=hashlib.sha256(jar.read_bytes()).hexdigest()
 Path('policy.json').write_text(json.dumps(table,indent=2)+'\n')
print(len(facts),'class files verified')
