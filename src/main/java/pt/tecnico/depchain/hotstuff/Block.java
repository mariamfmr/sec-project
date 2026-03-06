package pt.tecnico.depchain.hotstuff;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Block
 *  ├─ id
 *  ├─ parent
 *  ├─ commands
 *  └─ round
 */
public class Block {
    private final String id;
    private final String parent;
    private final Set<String> commands;
    private final int round;

    public Block(String id, String parent, Set<String> commands, int round) {
        this.id = id;
        this.parent = parent;
        this.commands = (commands == null) ? Collections.emptySet() : new HashSet<>(commands);
        this.round = round;
    }

    public String getId() {
        return id;
    }

    public String getParent() {
        return parent;
    }

    public Set<String> getCommands() {
        return Collections.unmodifiableSet(commands);
    }

    public int getRound() {
        return round;
    }
}