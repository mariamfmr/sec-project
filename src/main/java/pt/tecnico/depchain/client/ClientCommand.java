package pt.tecnico.depchain.client;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Base64;


/**
 * ClientCommand represents a command sent by a client to the service.
 */
public class ClientCommand implements Serializable {
    final String clientId;
    final String requestId;
    final String command;

    private static final String CLIENT_PREFIX = "CLIENTREQ::";

    // Constructs a new ClientCommand with the given client ID, request ID, and command string.
    public ClientCommand(String clientId, String requestId, String command) {
        this.clientId = clientId;
        this.requestId = requestId;
        this.command = command;
    }

    public String getClientId() { return clientId; }

    public String getRequestId() { return requestId; }

    public String getCommand() { return command; }

    public static String encodeClientCommand(String clientId, String requestId, String command) {
        String b64 = Base64.getEncoder().encodeToString(command.getBytes(StandardCharsets.UTF_8));
        return CLIENT_PREFIX + clientId + "::" + requestId + "::" + b64;
    }

    public static ClientCommand decodeClientCommand(String value) {
        try {
            if (value == null || !value.startsWith(CLIENT_PREFIX)) return null;
            String[] p = value.split("::", 4);
            if (p.length != 4) return null;
            String clientId = p[1];
            String requestId = p[2];
            String cmd = new String(Base64.getDecoder().decode(p[3]), StandardCharsets.UTF_8);
            return new ClientCommand(clientId, requestId, cmd);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "ClientCommand{"
            + "clientId='" + clientId + '\'' + ", requestId='" + requestId + '\'' + ", command='" + command + '\'' +
            '}';
    }
}