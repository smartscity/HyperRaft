# Local native probe qualification alongside S3

This is a non-timed correctness fixture of the work-in-progress common harness,
not part of the S3 production checkpoint or a measured Benchmark. The receipt
pins its actual agent JAR and recording SHA; the new probe and fixture sources
are retained here. It sent four real Aeron messages across threads, with two
committed claims and two positive offers, and verified original receiver bytes.
The final common harness must repeat this fixture in Actions and qualify its
own JAR SHA before timing. This older receipt cannot qualify a different JAR.
