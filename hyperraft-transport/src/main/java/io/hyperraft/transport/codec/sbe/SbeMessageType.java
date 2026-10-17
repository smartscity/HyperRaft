package io.hyperraft.transport.codec.sbe;

/**
 * Identifies one exact SBE message layout using the standard uint16 header.
 *
 * <p>Schema/template pairs are unique within one assembled application codec.
 * Version and fixed block length are matched exactly before business decoding.
 */
public record SbeMessageType(int schemaId, int templateId, int version, int blockLength) {
    public SbeMessageType {
        if (schemaId < 0 || schemaId >= 65535 || templateId < 0 || templateId >= 65535
                || version < 0 || version >= 65535 || blockLength < 0 || blockLength >= 65535) {
            throw new IllegalArgumentException("SBE header fields must be in [0, 65534]");
        }
    }

    int identity() {
        return (schemaId << 16) | templateId;
    }
}
