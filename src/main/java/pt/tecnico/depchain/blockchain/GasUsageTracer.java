
package pt.tecnico.depchain.blockchain;

import org.hyperledger.besu.evm.frame.MessageFrame;
import org.hyperledger.besu.evm.tracing.OperationTracer;
import org.apache.tuweni.bytes.Bytes;
    
public class GasUsageTracer implements OperationTracer {
    private long initialGas = -1L;
    private long finalGas = -1L;
    private MessageFrame.State topLevelFinalState = null;
    private Bytes topLevelOutput = Bytes.EMPTY;
    private boolean sawTopLevelRevertOpcode = false;

    @Override
    public void traceContextEnter(MessageFrame frame) {
        if (isTopLevelFrame(frame)) {
            initialGas = frame.getRemainingGas();
        }
    }

    @Override
    public void traceContextExit(MessageFrame frame) {
        if (isTopLevelFrame(frame)) {
            finalGas = frame.getRemainingGas();
            topLevelFinalState = frame.getState();
            topLevelOutput = frame.getOutputData();
        }
    }

    @Override
    public void tracePreExecution(MessageFrame frame) {
        // `require` compiles to REVERT (0xfd). Mark it at top-level message call depth
        // so failed calls are surfaced as REVERT in TxResult.
        if ((frame.getDepth() == 0 || frame.getDepth() == 1)
            && frame.getCurrentOperation() != null
            && frame.getCurrentOperation().getOpcode() == 0xfd) {
            sawTopLevelRevertOpcode = true;
        }
    }

    void ensureSuccessful(String operation) {
        if (sawTopLevelRevertOpcode) {
            throw new IllegalStateException(operation + " failed with REVERT opcode");
        }

        if (topLevelFinalState == MessageFrame.State.REVERT ||
            topLevelFinalState == MessageFrame.State.EXCEPTIONAL_HALT) {
            throw new IllegalStateException(operation + " failed with state: " + topLevelFinalState);
        }
    }

    long gasUsed() {
        if (initialGas >= 0L && finalGas >= 0L && finalGas <= initialGas) {
            return initialGas - finalGas;
        }
        throw new IllegalStateException("Gas measurement failed");
    }

    String outputDataHex() {
        return topLevelOutput == null ? "0x" : topLevelOutput.toHexString();
    }

    private boolean isTopLevelFrame(MessageFrame frame) {
        return frame.getDepth() == 0 || frame.getMessageStackSize() <= 1;
    }
}