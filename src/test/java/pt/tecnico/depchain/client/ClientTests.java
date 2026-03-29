package pt.tecnico.depchain.client;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;

import pt.tecnico.depchain.client.ClientReply;
import pt.tecnico.depchain.client.DepChainClient;
import pt.tecnico.depchain.membership.Membership;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientTests {
    
    @Test
    // Tests that awaitReply correctly waits for f+1 matching replies and handles Byzantine replies.
    void testAwaitReplyWithFPlusOneCorrectReplies() throws Exception {
        String id = "client1";
        PrivateKey privateKey = Membership.getPrivateKey(id);
        PublicKey publicKey = Membership.getPublicKey(id);
        KeyPair keyPair = new KeyPair(publicKey, privateKey);
        DepChainClient client = new DepChainClient("client1", keyPair);

        // Simulate replies with null returnData
        ClientReply reply1 = new ClientReply("replica1", "req1", 1, true, null, "RETURN");
        ClientReply reply2 = new ClientReply("replica2", "req1", 1, true, null, "RETURN");
        ClientReply reply3 = new ClientReply("replica3", "req1", 1, true, "data2", "RETURN"); // Byzantine reply

        client.trackReply(reply1);
        client.trackReply(reply2);
        client.trackReply(reply3);

        // Wait for f+1 matching replies
        ClientReply result = client.awaitReply("req1", 5000);

        assertNotNull(result);
        assertNull(result.getReturnData());
    }
}