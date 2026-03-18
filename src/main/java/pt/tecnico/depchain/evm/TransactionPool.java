package pt.tecnico.depchain.evm;

import java.util.LinkedList;
import java.util.Queue;

public class TransactionPool {
    private final Queue<Transaction> transactionQueue = new LinkedList<>();

    public void addTransaction(Transaction tx) {
        transactionQueue.add(tx);
        System.out.println("Transaction added: " + tx.getFrom() + " -> " + tx.getTo() + " : " + tx.getValue());
    }

    public Transaction getNextTransaction() {
        return transactionQueue.poll();
    }

    public boolean isEmpty() {
        return transactionQueue.isEmpty();
    }
}