# DepChain - Group23

A Java/Maven prototype of a Byzantine fault-tolerant blockchain-style log using a HotStuff-inspired consensus flow.

## Project layout

- `src/main/java/pt/tecnico/depchain/hotstuff` - consensus logic and replica runtime
- `src/main/java/pt/tecnico/depchain/network` - UDP links (fair-loss, stubborn, perfect, authenticated)
- `src/main/java/pt/tecnico/depchain/membership` - membership and key loading
- `src/main/java/pt/tecnico/depchain/client` - interactive client
- `src/test/java/pt/tecnico/depchain` - integration and network/crypto tests
- `scripts` - helper scripts to generate keystores and threshold keys

## Prerequisites

- Java 21+
- Maven 3.8+
- `keytool` (included with JDK)

## Setup

1. Build project:

```bash
mvn clean compile
```

2. Generate replica keystore:

```bash
./scripts/generate_keystore.sh
```

3. Generate client keystore:

```bash
./scripts/generate_client_keystore.sh
```

4. Generate threshold keys:

```bash
./scripts/generate_threshold_keys.sh
```

## Quick run

You can launch all replicas and both clients automatically (uses `gnome-terminal` or `x-terminal-emulator`):

```bash 
./scripts/run.sh
```

This script compiles the project and opens new terminal windows for:

- `replica1` to `replica4`
- `client1` and `client2`

If no supported terminal launcher is found, it prints the commands so you can run them manually.

## Run replicas

In separate terminals, start one process per replica:

```bash
mvn -q exec:java -Dexec.mainClass=pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher -Dexec.args="replica1 9001"
mvn -q exec:java -Dexec.mainClass=pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher -Dexec.args="replica2 9002"
mvn -q exec:java -Dexec.mainClass=pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher -Dexec.args="replica3 9003"
mvn -q exec:java -Dexec.mainClass=pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher -Dexec.args="replica4 9004"
```

## Run a client

Start a client in another terminal:

```bash
mvn -q exec:java -Dexec.mainClass=pt.tecnico.depchain.client.ClientMain -Dexec.args="client1"
```

Type commands in the prompt. Use `exit` to quit.

## Tests

Run all tests:

```bash
mvn test
```

Run focused suites:

```bash
mvn -Dtest=HotStuffIntegrationTest test
mvn -Dtest=AuthenticatedPerfectLinkTest test
```

## Notes

- Membership files are loaded from:
  - `src/main/java/pt/tecnico/depchain/membership/membership.csv`
  - `src/main/java/pt/tecnico/depchain/membership/clients.csv`
- Keystores/keys are expected in:
  - `src/main/java/pt/tecnico/depchain/keys`
