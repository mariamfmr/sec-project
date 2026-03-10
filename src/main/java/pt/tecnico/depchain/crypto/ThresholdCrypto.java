package pt.tecnico.depchain.crypto;

import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigInteger;
import threshsig.Dealer;
import threshsig.GroupKey;
import threshsig.KeyShare;
import threshsig.SigShare;

/**
 * Utility class for Shoup threshold RSA signatures.
 *
 * GroupKey and KeyShare are not Serializable, so we serialise their fields
 * manually with DataOutputStream.
 */
public final class ThresholdCrypto {
    private static final int RSA_BIT_LENGTH = 1024;

    private ThresholdCrypto() {}

    // Generate a (k-of-n) RSA threshold keypair.
    public static Object[] generateKeys(int k, int n) throws Exception {
        Dealer dealer = new Dealer(RSA_BIT_LENGTH);
        dealer.generateKeys(k, n);
        Object[] result = new Object[n + 1];
        result[0] = dealer.getGroupKey();
        KeyShare[] shares = dealer.getShares();
        for (int i = 0; i < n; i++) {
            result[i + 1] = shares[i];
        }
        return result;
    }

    // GroupKey serialisation with format: k (int), l (int), e (BigInt), n (BigInt)
    public static void saveGroupKey(GroupKey gk, String path) throws IOException {
        // GroupKey(k, l, keysize, v, e, n) but keysize and v are unused
        try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(path))) {
            dos.writeInt(gk.getK());
            dos.writeInt(gk.getL());
            writeBigInt(dos, gk.getExponent());
            writeBigInt(dos, gk.getModulus());
        }
    }

    // Loads a GroupKey from a file via deserialization.
    public static GroupKey loadGroupKey(String path) throws IOException {
        try (DataInputStream dis = new DataInputStream(new FileInputStream(path))) {
            int k = dis.readInt();
            int l = dis.readInt();
            BigInteger e = readBigInt(dis);
            BigInteger n = readBigInt(dis);
            return new GroupKey(k, l, 0, BigInteger.ZERO, e, n);
        }
    }

    // KeyShare serialisation with format: id (int), secret (BigInt), verifier (BigInt), groupVerifier (BigInt)
    public static void saveKeyShare(KeyShare ks, String path) throws IOException {
        try {
            Field gvField = KeyShare.class.getDeclaredField("groupVerifier");
            gvField.setAccessible(true);
            // groupVerifier has no public getter so it's accessed via reflection.
            BigInteger groupVerifier = (BigInteger)gvField.get(ks);
            try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(path))) {
                dos.writeInt(ks.getId());
                writeBigInt(dos, ks.getSecret());
                writeBigInt(dos, ks.getVerifier());
                writeBigInt(dos, groupVerifier);
            }
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new IOException("Cannot read KeyShare.groupVerifier via reflection", e);
        }
    }

    // Loads a KeyShare from a file using deserialization and a GroupKey.
    public static KeyShare loadKeyShare(String path, GroupKey gk) throws IOException {
        // Requires the GroupKey to recompute n and delta
        try (DataInputStream dis = new DataInputStream(new FileInputStream(path))) {
            int id = dis.readInt();
            BigInteger secret = readBigInt(dis);
            BigInteger verifier = readBigInt(dis);
            BigInteger groupVerifier = readBigInt(dis);
            BigInteger n = gk.getModulus();
            BigInteger delta = factorial(gk.getL());
            KeyShare ks = new KeyShare(id, secret, n, delta);
            ks.setVerifiers(verifier, groupVerifier);
            return ks;
        }
    }

    // Produce a partial signature (SigShare) for the given message bytes.
    public static SigShare sign(byte[] message, KeyShare share) { return share.sign(message); }

    
    // Combines and validates k SigShares into a single signature for QC storage.
    public static byte[] combine(byte[] message, SigShare[] shares, GroupKey groupKey) throws Exception {
        boolean ok = SigShare.verify(message, shares, groupKey.getK(), groupKey.getL(), groupKey.getModulus(),
                                     groupKey.getExponent());
        if (!ok) throw new Exception("SigShare verification failed: one or more shares are invalid");
        return packShares(shares);
    }

    // Combines the first valid k-sized subset of SigShares into a single signature, tolerating up to f invalid shares.
    // Exhaustively tries all C(n, k) subsets of size k and returns the first valid combination or throws if none exist.
    public static byte[] combineFirstValid(byte[] message, SigShare[] candidates, GroupKey groupKey) throws Exception {
        int k = groupKey.getK();
        int n = candidates.length;
        if (n < k) {
            throw new Exception("Not enough shares: need " + k + ", have " + n);
        }
        // Fast path: only one possible combination
        if (n == k) {
            return combine(message, candidates, groupKey);
        }
        // Enumerate all C(n, k) subsets using the standard next-combination algorithm.
        // This tolerates up to (n - k) = f Byzantine-faulty shares.
        int[] indices = new int[k];
        for (int i = 0; i < k; i++) indices[i] = i;
        Exception lastFailure = null;
        while (true) {
            SigShare[] subset = new SigShare[k];
            for (int i = 0; i < k; i++) subset[i] = candidates[indices[i]];
            try {
                return combine(message, subset, groupKey);
            } catch (Exception e) {
                lastFailure = e;
            }
            // Advance to the next k-combination
            int i = k - 1;
            while (i >= 0 && indices[i] == i + n - k) i--;
            if (i < 0) break;
            indices[i]++;
            for (int j = i + 1; j < k; j++) indices[j] = indices[j - 1] + 1;
        }
        throw new Exception("No valid k-subset found among " + n + " candidates", lastFailure);
    }

    // Verify a packed set of SigShares (as stored in a QC) against the group public key.
    public static boolean verify(byte[] message, byte[] packedShares, GroupKey groupKey) {
        try {
            SigShare[] shares = unpackShares(packedShares);
            return SigShare.verify(message, shares, groupKey.getK(), groupKey.getL(), groupKey.getModulus(),
                                   groupKey.getExponent());
        } catch (Exception e) {
            return false;
        }
    }

    // SigShare serialisation with format: id (int), sig (BigInt), z (BigInt), c (BigInt),
    //         shareVerifier (BigInt), groupVerifier (BigInt)
    public static byte[] sigShareToBytes(SigShare share) throws IOException {
        // Verifier is package-private so we access its fields via reflection.
        try {
            Field verField = SigShare.class.getDeclaredField("sigVerifier");
            verField.setAccessible(true);
            Object ver = verField.get(share);
            Class<?> verClass = ver.getClass();
            Method mZ = verClass.getMethod("getZ");
            mZ.setAccessible(true);
            Method mC = verClass.getMethod("getC");
            mC.setAccessible(true);
            Method mSV = verClass.getMethod("getShareVerifier");
            mSV.setAccessible(true);
            Method mGV = verClass.getMethod("getGroupVerifier");
            mGV.setAccessible(true);
            BigInteger z = (BigInteger)mZ.invoke(ver);
            BigInteger c = (BigInteger)mC.invoke(ver);
            BigInteger sv = (BigInteger)mSV.invoke(ver);
            BigInteger gv = (BigInteger)mGV.invoke(ver);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeInt(share.getId());
            writeBigInt(dos, share.getSig());
            writeBigInt(dos, z);
            writeBigInt(dos, c);
            writeBigInt(dos, sv);
            writeBigInt(dos, gv);
            return baos.toByteArray();
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot access SigShare.sigVerifier via reflection", e);
        }
    }

    // Deserializes a SigShare from a byte array using deserialization.
    public static SigShare sigShareFromBytes(byte[] bytes) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(bytes));
        int id = dis.readInt();
        BigInteger sig = readBigInt(dis);
        BigInteger z = readBigInt(dis);
        BigInteger c = readBigInt(dis);
        BigInteger sv = readBigInt(dis);
        BigInteger gv = readBigInt(dis);
        try {
            // threshsig.Verifier is package-private; construct via reflection
            Class<?> verClass = Class.forName("threshsig.Verifier");
            Constructor<?> verCtor = verClass.getDeclaredConstructors()[0];
            verCtor.setAccessible(true);
            Object ver = verCtor.newInstance(z, c, sv, gv);
            // SigShare 3-param ctor: SigShare(int, BigInteger, Verifier)
            Constructor<?> ssCtor = null;
            for (Constructor<?> ctor : SigShare.class.getDeclaredConstructors()) {
                if (ctor.getParameterCount() == 3) {
                    ssCtor = ctor;
                    break;
                }
            }
            return (SigShare)ssCtor.newInstance(id, sig, ver);
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot reconstruct SigShare via reflection", e);
        }
    }

    // Packs array of SigShares to a single byte array (QC storage)
    private static byte[] packShares(SigShare[] shares) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeInt(shares.length);
        for (SigShare s : shares) {
            byte[] item = sigShareToBytes(s);
            dos.writeInt(item.length);
            dos.write(item);
        }
        return baos.toByteArray();
    }

    // Unpacks a byte array into an array of SigShares.
    private static SigShare[] unpackShares(byte[] data) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(data));
        int count = dis.readInt();
        SigShare[] shares = new SigShare[count];
        for (int i = 0; i < count; i++) {
            int len = dis.readInt();
            byte[] item = new byte[len];
            dis.readFully(item);
            shares[i] = sigShareFromBytes(item);
        }
        return shares;
    }

    // Writes a BigInteger to a DataOutputStream
    private static void writeBigInt(DataOutputStream dos, BigInteger bi) throws IOException {
        byte[] b = bi.toByteArray();
        dos.writeInt(b.length);
        dos.write(b);
    }

    // Reads a BigInteger from a DataInputStream
    private static BigInteger readBigInt(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        byte[] b = new byte[len];
        dis.readFully(b);
        return new BigInteger(b);
    }

    // Computes the factorial of an integer
    private static BigInteger factorial(int l) {
        BigInteger x = BigInteger.ONE;
        for (int i = 1; i <= l; i++) x = x.multiply(BigInteger.valueOf(i));
        return x;
    }
}
