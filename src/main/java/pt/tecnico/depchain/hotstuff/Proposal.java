package pt.tecnico.depchain.hotstuff;

import java.util.Set;

/**
 * Proposal
 *  ├─ block
 *  └─ QC
 */
public class Proposal {
    private final Block block;
    public final int viewNumber;
    public final QuorumCertificate justification;

    public Proposal(Block block, QuorumCertificate qc, int curRound) {
        this.block = block;
        this.viewNumber = curRound;
        this.justification = qc;
    }

    public Block getBlock() {
        return block;
    }

    public QuorumCertificate getJustification() {
        return justification;
    }

    public int getRoundNumber() {
        return block != null ? block.getRound() : 0;
    }
}