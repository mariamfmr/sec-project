package pt.tecnico.depchain.hotstuff;

import java.io.Serializable;

/**
 * Node
 *  ├─ parent
 *  └─ command
 */
public class Node implements Serializable {
    private final Node parent;
    private final String command;
    private final String id;

    public Node(Node parent, String command) {
        this.parent = parent;
        this.command = command;
        this.id = generateId();
    }

    public Node getParent() {
        return parent;
    }

    public String getCommand() {
        return command;
    }

    public String getId() {
        return id;
    }

    private String generateId() {
        if (parent == null) {
            return Integer.toString(0);
        } else {
            return Integer.toString((Integer.parseInt(parent.id) + 1));
        }
    }

    public boolean equals(Node other) {
        if (other == null) return false;
        if (!this.command.equals(other.command)) return false;
        if (this.parent == null && other.parent == null) return true;
        if (this.parent == null || other.parent == null) return false;
        return this.parent.equals(other.parent);
    }
}