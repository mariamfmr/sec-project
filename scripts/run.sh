#!/bin/bash

# Open terminal for replica1
gnome-terminal -- bash -c "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher' -Dexec.args='replica1 9001'; exec bash"

# Open terminal for replica2
gnome-terminal -- bash -c "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher' -Dexec.args='replica2 9002'; exec bash"

# Open terminal for replica3
gnome-terminal -- bash -c "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher' -Dexec.args='replica3 9003'; exec bash"

# Open terminal for replica4
gnome-terminal -- bash -c "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher' -Dexec.args='replica4 9004'; exec bash"

# Open terminal for client1
gnome-terminal -- bash -c "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.client.ClientMain' -Dexec.args='client1'; exec bash"