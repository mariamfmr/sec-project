package pt.tecnico.depchain.client;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.io.*;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketTimeoutException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.Signature;
import java.util.HashMap;
import java.util.Map;

public class DepChainClient implements Closeable {
    private final String clientId;
    private final KeyPair keyPair;
    private final DatagramSocket socket;
    private final int n;
    private final int f;
    private final int quorum;

    public DepChainClient(String clientId, KeyPair keyPair, int localPort) throws Exception {
        this.clientId = clientId;
        this.keyPair = keyPair;
        this.socket = new DatagramSocket(localPort);
        this.n = Membership.getMembersPorts().size();
        this.f = (n - 1) / 3;
        this.quorum = 2 * f + 1;
    }

    public String append(String command, long timeoutMs) throws Exception {
        ClientRequest req = new ClientRequest(clientId, command);
        req.setSignature(CryptoUtils.sign(req.signingBytes(), keyPair.getPrivate()));

        byte[] payload = CryptoUtils.serializeObject(req);

        // connect to one replica

        // wait for 2f+1 valid replies for this requestId
        long deadline = System.currentTimeMillis() + timeoutMs;
        Map<String, ClientReply> validByReplica = new HashMap<>();

        while (System.currentTimeMillis() < deadline) { // TODO
            int left = (int) Math.max(1, deadline - System.currentTimeMillis());
            socket.setSoTimeout(left);

            try {
                byte[] buf = new byte[8192];
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                socket.receive(pkt);

                Object obj = CryptoUtils.deserialize(pkt.getData(), pkt.getLength());
                if (!(obj instanceof ClientReply)) continue;

                ClientReply rep = (ClientReply) obj;
                if (!req.getRequestId().equals(rep.getRequestId())) continue;
                if (!rep.isExecuted()) continue;
                if (!verifyReply(rep)) continue;

                validByReplica.put(rep.getReplicaId(), rep);
                if (validByReplica.size() >= quorum) {
                    return req.getRequestId();
                }
            } catch (SocketTimeoutException ignored) {
                break;
            }
        }

        throw new IllegalStateException("Timeout waiting for " + quorum + " valid replies");
    }

    public static boolean verifyClientRequest(ClientRequest req) {
        try {
            PublicKey clientPk = Membership.getPublicKey(req.getClientId());
            if (clientPk == null || req.getSignature() == null) return false;

            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(clientPk);
            verifier.update(req.signingBytes());
            return verifier.verify(req.getSignature());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean verifyReply(ClientReply rep) {
        try {
            PublicKey pk = Membership.getPublicKey(rep.getReplicaId());
            if (pk == null || rep.getSignature() == null) return false;

            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(pk);
            sig.update(rep.signingBytes());
            return sig.verify(rep.getSignature());
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void close() {
        socket.close();
    }
}