package io.hyperraft.storage.election;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.NodeId;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

class ElectionMetadataCodecTest {
    private final ElectionMetadataCodec codec = new ElectionMetadataCodec();

    @Test
    void preservesV1MetadataBytesAndAbsentVote() {
        ElectionMetadata metadata = new ElectionMetadata(7, new NodeId("n"));
        byte[] fixture =
                HexFormat.of().parseHex("4852454d000000010000000000000007000000016e86588e7a");
        assertArrayEquals(fixture, codec.encode(metadata));
        assertEquals(metadata, codec.decode(fixture));
        ElectionMetadata noVote = new ElectionMetadata(8, null);
        assertEquals(noVote, codec.decode(codec.encode(noVote)));
    }

    @Test
    void rejectsCorruptionAndPreservesEncodedVoteLimit() {
        byte[] encoded = codec.encode(new ElectionMetadata(7, new NodeId("n")));
        encoded[16] = 1;
        assertThrows(IllegalStateException.class, () -> codec.decode(encoded));
        byte[] badChecksum = codec.encode(new ElectionMetadata(7, null));
        badChecksum[badChecksum.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> codec.decode(badChecksum));
        ElectionMetadata boundary = new ElectionMetadata(7, new NodeId("é".repeat(512)));
        assertEquals(boundary, codec.decode(codec.encode(boundary)));
        assertThrows(
                IllegalArgumentException.class,
                () -> codec.encode(new ElectionMetadata(7, new NodeId("é".repeat(513)))));
    }
}
