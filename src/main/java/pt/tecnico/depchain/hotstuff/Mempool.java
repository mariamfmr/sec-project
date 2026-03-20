package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.evm.Transaction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.LinkedList;
import java.util.concurrent.ConcurrentHashMap;

public class Mempool {
    
    private final Queue<Transaction> transactions = new LinkedList<>();
    private final Set<String> txKeys = ConcurrentHashMap.newKeySet();

    /**
     * Add a transaction to the mempool if not already present.
     */
    public synchronized void add(Transaction tx) {
        if (tx == null) return;
        
        String key = txKey(tx);
        if (!txKeys.contains(key)) {
            transactions.offer(tx);
            txKeys.add(key);
        }
    }

    /**
     * Get all pending transactions.
     */
    public synchronized List<Transaction> getPending(boolean sortByFee) {
        List<Transaction> pending = new ArrayList<>(transactions);
        
        if (sortByFee) {
            pending.sort(Comparator.comparingLong((Transaction t) ->
                    t.calculateTransactionFee(t.getGasLimit())).reversed());
        }
        
        return pending;
    }

    /**
     * Get all pending transactions (unsorted).
     */
    public synchronized List<Transaction> getPending() {
        return getPending(false);
    }

    /**
     * Remove transactions from the mempool (called after block is committed).
     */
    public synchronized void remove(List<Transaction> committedTxs) {
        if (committedTxs == null || committedTxs.isEmpty()) return;
        
        Set<String> committedKeys = new java.util.HashSet<>();
        for (Transaction tx : committedTxs) {
            committedKeys.add(txKey(tx));
        }
        
        txKeys.removeAll(committedKeys);
        
        transactions.removeIf(tx -> committedKeys.contains(txKey(tx)));
    }

    /**
     * Check if a transaction exists in the mempool.
     */
    public synchronized boolean contains(Transaction tx) {
        return txKeys.contains(txKey(tx));
    }

    /**
     * Get mempool size.
     */
    public synchronized int size() {
        return transactions.size();
    }

    /**
     * Clear all transactions from the mempool.
     */
    public synchronized void clear() {
        transactions.clear();
        txKeys.clear();
    }

    /**
     * Generate a unique key for a transaction based on its fields.
     */
    private String txKey(Transaction tx) {
        return String.join("|",
            tx.getFrom() == null ? "null" : tx.getFrom(),
            tx.getTo() == null ? "null" : tx.getTo(),
            Long.toString(tx.getValue()),
            Long.toString(tx.getGasLimit()),
            Long.toString(tx.getGasPrice()),
            Long.toString(tx.getNonce()),
            tx.getInput() == null ? "" : tx.getInput());
    }
}
