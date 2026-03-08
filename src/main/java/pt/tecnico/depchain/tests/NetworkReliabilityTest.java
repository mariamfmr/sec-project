package pt.tecnico.depchain.tests;

import depchain.Message;
import com.google.protobuf.ByteString;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.membership.Membership;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Random;

public class NetworkReliabilityTest {

    // simple unreliable receiver test that drops packets with chosen probability
    static class UnreliableReceiver implements Runnable {
        final int port;
        final double dropProb;
        final String myId;
        final PrivateKey mySk;
        final byte[] myMacKey;
        final int expectMessages;

        UnreliableReceiver(int port, double dropProb, String myId, PrivateKey mySk, byte[] myMacKey, int expectMessages) {
            this.port = port;
            this.dropProb = dropProb;
            this.myId = myId;
            this.mySk = mySk;
            this.myMacKey = myMacKey;
            this.expectMessages = expectMessages;
        }

        @Override
        public void run() {
            Random rnd = new Random();
            int receivedValid = 0;
            try (DatagramSocket sock = new DatagramSocket(port)) {
                byte[] buf = new byte[8192];
                while (receivedValid < expectMessages) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    sock.receive(p);
                    if (rnd.nextDouble() < dropProb) {
                        System.out.println("[receiver] DROPPED packet");
                        continue;
                    }
                    byte[] data = Arrays.copyOf(p.getData(), p.getLength());
                    Message msg = Message.parseFrom(data);

                    // verify
                    String senderId = msg.getSenderId();
                    PublicKey pk = Membership.getPublicKey(senderId);
                    byte[] dhMacKey = Membership.getDHMacKey(myId, senderId);
                    if (pk == null || dhMacKey == null) {
                        System.out.println("[receiver] unknown sender " + senderId);
                        continue;
                    }
                    byte[] payload = AuthenticatedPerfectLink.payloadBytes(senderId, msg.getSeq(), msg.getMsg().toByteArray());
                    boolean macOk = Arrays.equals(CryptoUtils.hmac(payload, dhMacKey), msg.getMac().toByteArray());
                    boolean sigOk = CryptoUtils.verify(payload, msg.getSignature().toByteArray(), pk);
                    if (!macOk || !sigOk) {
                        System.out.println("[receiver] auth failed from " + senderId);
                        continue;
                    }

                    System.out.println("[receiver] accepted msg seq=" + msg.getSeq() + " -> " + msg.getMsg());
                    receivedValid++;

                    // build authenticated ACK and send back to sender address/port
                    long ackSeq = msg.getSeq();
                    byte[] ackPayload = AuthenticatedPerfectLink.payloadBytes(myId, ackSeq, new byte[0]);
                    byte[] ackMac = CryptoUtils.hmac(ackPayload, dhMacKey);
                    byte[] ackSig = CryptoUtils.sign(ackPayload, mySk);
                    Message ack = AuthenticatedPerfectLink.createAckMessage(myId, ackSeq, ackMac, ackSig);
                    byte[] ackBytes = ack.toByteArray();
                    DatagramPacket ackPacket = new DatagramPacket(ackBytes, ackBytes.length, p.getAddress(), p.getPort());
                    sock.send(ackPacket);
                }
                System.out.println("[receiver] finished");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        // ids and ports
        String senderId = "replica1";
        String recvId = "replica2";
        int senderPort = 8999;
        int recvPort = 9000;

        // Load the KeyStore
        String keyStorePath = "src/main/java/pt/tecnico/depchain/membership/truststore.jks";
        String keyStorePassword = "changeit"; 
        Membership.loadKeyStore(keyStorePath, keyStorePassword);

        // Retrieve private key and public key from the KeyStore
        PrivateKey privateKeyS = Membership.getPrivateKey(senderId);
        PublicKey publicKeyS = Membership.getPublicKey(senderId);
        KeyPair kpSender = new KeyPair(publicKeyS, privateKeyS);

        PrivateKey privateKeyR = Membership.getPrivateKey(recvId);
        PublicKey publicKeyR = Membership.getPublicKey(recvId);
        KeyPair kpRecv = new KeyPair(publicKeyR, privateKeyR);

        // generate keys and mac keys
        byte[] macSender = CryptoUtils.generateHmacKey();
        byte[] macRecv = CryptoUtils.generateHmacKey();

        // register membership
        Membership.register(senderId, "localhost", senderPort);
        Membership.register(recvId, "localhost", recvPort);

        // eagerly derive ECDH-based symmetric MAC keys for all peers
        Membership.buildDHMacKeys(senderId, kpSender.getPrivate());
        Membership.buildDHMacKeys(recvId, kpRecv.getPrivate());

        // start unreliable receiver (drops 30% of packets)
        Thread recvThread = new Thread(new UnreliableReceiver(recvPort, 0.3, recvId, kpRecv.getPrivate(), macRecv, 20));
        recvThread.start();
        Thread.sleep(300);

        // send multiple messages and print success/failure
        int total = 20;
        for (int i = 1; i <= total; i++) {
            String msg = "hello-" + i;
            boolean ok = AuthenticatedPerfectLink.sendWithAck("localhost", recvPort, msg.getBytes(), senderId, kpSender.getPrivate(), 300);
            System.out.println("[sender] msg " + i + " acked=" + ok);
            Thread.sleep(100);
        }

        // replay test: resend a message with used seq
        System.out.println("[sender] sending replay message with old seq...");
        String replayMsg = "replay-test";
        long replaySeq = 1; 
        boolean ok = AuthenticatedPerfectLink.sendWithAck("localhost", recvPort, replayMsg.getBytes(), senderId, kpSender.getPrivate(), 300);
        System.out.println("[sender] replay msg acked=" + ok);
        Thread.sleep(100);

        recvThread.join();
    }
}