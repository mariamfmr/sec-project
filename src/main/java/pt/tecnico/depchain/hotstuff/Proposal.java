package pt.tecnico.depchain.hotstuff;

import java.util.Set;

public class Proposal {
    public final String id;
    public final Set<String> commands;
    public final String proposerId;
    public final String parent;
    public final int viewNumber;
    public final String justification;

    public Proposal(String id, Set<String> commands, String proposerId, String parent, int viewNumber, String justification) {
        this.id = id;
        this.commands = commands;
        this.proposerId = proposerId;
        this.parent = parent;
        this.viewNumber = viewNumber;
        this.justification = justification;
    }
}