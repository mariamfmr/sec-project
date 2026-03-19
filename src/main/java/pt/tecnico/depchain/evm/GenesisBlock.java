package pt.tecnico.depchain.evm;

import java.util.Collections;

public class GenesisBlock extends Block {
    public GenesisBlock() {
        super(0L, "0x0", "0", Collections.emptyList());
    }
}