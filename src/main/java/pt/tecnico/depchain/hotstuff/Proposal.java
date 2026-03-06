package pt.tecnico.depchain.hotstuff;

import java.util.Set;

/**
 * Proposal
 *  ├─ block
 *  ├─ QC
 *  └─ leaderId
 */
public class Proposal {
    // New structure
    private final Block block;
    private final QuorumCertificate qc;
    private final String leaderId;

    // Backward-compatible aliases (optional but useful to avoid breaking existing code)
    public final String id;
    public final Set<String> commands;
    public final String proposerId;
    public final String parent;
    public final int viewNumber;
    public final String justification;

    public Proposal(Block block, QuorumCertificate qc, String leaderId) {
        this.block = block;
        this.qc = qc;
        this.leaderId = leaderId;

        this.id = block != null ? block.getId() : null;
        this.commands = block != null ? block.getCommands() : null;
        this.proposerId = leaderId;
        this.parent = block != null ? block.getParent() : null;
        this.viewNumber = block != null ? block.getRound() : 0;
        this.justification = qc != null ? qc.getBlockId() : null;
    }

    public Block getBlock() {
        return block;
    }

    public QuorumCertificate getQc() {
        return qc;
    }

    public String getLeaderId() {
        return leaderId;
    }

    // Convenience methods
    public String getParent() {
        return block != null ? block.getParent() : null;
    }

    public int getViewNumber() {
        return block != null ? block.getRound() : 0;
    }
}