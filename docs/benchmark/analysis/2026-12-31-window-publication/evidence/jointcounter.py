from generate import *
import subprocess,shutil
base='hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/'
for name in sys.argv[2:]:
 target=Path('probes')/name
 target.mkdir(exist_ok=True,parents=True)
 def pick(f):
    p=Path(name)/Path(f).name
    return p.read_text() if p.exists() else read(f)
 def write(f,s):
    (target/Path(f).name).write_text(s)
 write('FlightCounts.java','''package bench;
import java.util.*;
public final class FlightCounts {
    private static volatile boolean active;
    private static final long[][] lanes = new long[4][32];
    public static void start() { active = true; }
    public static void record(int owner,int index,long value) {
        if(active) lanes[owner][index]+=value;
    }
    public static Object stop() {
        active=false;
        return Turns.rows(lanes);
    }
}''')
 f='harness/NormalProcessCase.java'
 s=rep(Path(f).read_text(),'        phase.join("verified");','        bench.FlightCounts.start();\n        phase.join("verified");')
 write(f,rep(s,'        phase.join("checked");','        report.put("ledger",bench.FlightCounts.stop());\n        phase.join("checked");'))
 f=base+'AeronPeerTransport.java'
 s=rep(pick(f),'                boolean mediaProgress = media.invoked() && advanceMedia();','''                long sampleStart = System.nanoTime();
                boolean mediaProgress = media.invoked() && advanceMedia();
                long endMedia = System.nanoTime();''')
 s=rep(s,'                int attempted = pendingOffers(','''                long endReceive = System.nanoTime();
                int attempted = pendingOffers(''')
 s=rep(s,'                idle.afterTurn(!aborted[0]', '''                long endOffers = System.nanoTime();
                bench.FlightCounts.record(0,0,1);
                bench.FlightCounts.record(0,1,mediaProgress?1:0);
                bench.FlightCounts.record(0,2,fragments);
                bench.FlightCounts.record(0,3,attempted);
                bench.FlightCounts.record(0,4,settled);
                bench.FlightCounts.record(0,5,aborted[0]?1:0);
                bench.FlightCounts.record(0,6,endMedia-sampleStart);
                bench.FlightCounts.record(0,7,endReceive-endMedia);
                bench.FlightCounts.record(0,8,endOffers-endReceive);
                if (!mediaProgress && fragments==0 && attempted==0) {
                    bench.FlightCounts.record(0,9,1);
                    bench.FlightCounts.record(0,10,endMedia-sampleStart);
                }
                idle.afterTurn(!aborted[0]''')
 s=rep(s,'                            PeerMessage message;', '''                            bench.FlightCounts.record(0,11,1);
                            PeerMessage message;''')
 write(f,s)
 f=runtime+'LeaderReplicationFlow.java'
 s=rep(pick(f),'        var entries = attempt.replication().entries();','''        var entries = attempt.replication().entries();
        bench.FlightCounts.record(1, entries.isEmpty()?0:entries.size()==32?1:2,1);
        bench.FlightCounts.record(1,3,entries.size());''')
 write(f,s)
 f=runtime+'LeaderReplicationSession.java'
 s=rep(pick(f),'            if (acknowledged > replication.durableIndex()) {','''            bench.FlightCounts.record(1,4,1);
            if (acknowledged > replication.durableIndex()) {
                bench.FlightCounts.record(1,5,1);''')
 write(f,s)
 f=runtime+'FollowerAppendFlow.java'
 s=rep(pick(f),'                persist(batch, decision, configurationIndex);','''                persist(batch, decision, configurationIndex);
                if (decision.accepted()) {
                    bench.FlightCounts.record(2,batch.requests().size(),1);
                    bench.FlightCounts.record(2,4,decision.replacement().size());
                }''')
 write(f,s)
 f=runtime+'AppendMailbox.java'
 write(f,rep(pick(f),'    boolean isEmpty() {','''    int captureSize() { return count; }
    boolean isEmpty() {'''))
 f=runtime+'ReplicaInbox.java'
 write(f,rep(pick(f),'    synchronized boolean priorityWork() {','''    synchronized int captureSize() { return appends.captureSize(); }
    synchronized boolean priorityWork() {'''))
 f=runtime+'LeaderAppendFlow.java'
 s=rep(pick(f),'        var first = publication.first();','''        int before = opportunity.inbox().captureSize();
        int original = publication.entries().size();
        boolean blocked = opportunity.inbox().priorityWork();
        boolean cold = replication.waitingForStorage();
        int hand = handoff == null ? 0 : handoff.offered() == null ? 1 : 2;
        var first = publication.first();''')
 write(f,rep(s,'            submit(publication, candidate);','''            int finalSize = publication.entries().size();
            int group = finalSize<32?0:finalSize==32?1:finalSize==64?2:finalSize==96?3:4;
            int lacking = (96 - finalSize) / 32;
            int valid = original + before;
            int slot = valid<64?0:valid<96?1:blocked?2:cold?3:hand==2?4:5;
            bench.FlightCounts.record(3,group*6+slot,1);
            if (valid>=96 && group!=3 && !blocked && !cold && hand==2) bench.FlightCounts.record(1,8,1);
            if (valid>=96 && group!=3 && !blocked && !cold && hand!=2) bench.FlightCounts.record(1,9,1);
            bench.FlightCounts.record(1,10+sends.offers().size(),1);
            submit(publication, candidate);'''))
 f=storage+'PublicationJournal.java'
 s=rep(pick(f),'        io.force(channel, true);','''        long measuredStart = System.nanoTime();
        io.force(channel, true);
        JournalForces.record(target == LogIoObserver.ForceTarget.METADATA, measuredStart, System.nanoTime());''')
 write(f,rep(s,'        current = next;', '''        JournalForces.frame(0, current.latest().commitIndex(), next.latest().commitIndex(),
                next.latest().lastIndex(), entries.size());
        current = next;'''))
 dest=Path('sample')/name
 shutil.copytree('aligned',dest,dirs_exist_ok=True)
 subprocess.run(['nice','-n','14','javac','-J-XX:ActiveProcessorCount=1','-J-Xmx185m','-g','-parameters','--release','21','-processorpath','deps/lombok-1.18.48.jar','-cp','aligned:'+name+'/*:baseline/*:deps/*','-d',str(dest),*map(str,target.glob('*.java'))],check=True)
 print(name)
