# LAN Chat — Real-Time Java Messenger

A desktop chat application for computers on the same local network (Wi-Fi or Ethernet), written in **core Java 17+** with **Swing**, plain TCP sockets and no external libraries. One computer runs the **server**; any number of others connect as **clients** using the server's private IPv4 address and port.

![Client](screenshots/client-chat.png)
![Server](screenshots/server-dashboard.png)

> **Security notice:** this is a LAN demonstration project. Traffic is **not encrypted** and usernames are **not authentication** — anyone who can reach the port can pick any free name. Use it only on networks you trust.

## Features

- Username registration (3–16 letters, digits, `_`; unique, case-insensitive; no passwords)
- Global chat room with `[10:30 PM] Name: text` timestamps, sent/received styling
- Private messages: `/msg Rahul Hey!` (or double-click a user); never broadcast
- Live online-user list and count; join/leave notifications
- System notices: server started, connected, connection lost, duplicate username, invalid command
- Local chat history per username in `data/history/<username>.txt` (append-only, reloaded on start)
- Connection management: Connect / Disconnect / Reconnect, states `DISCONNECTED → CONNECTING → CONNECTED → RECONNECTING`, automatic reconnect with back-off after an unexpected loss or server restart, heartbeat to detect dead links
- Server dashboard: status, IPv4 addresses with copyable `ip:port`, user table, uptime, event log (also written to `data/logs/`)
- Optional UDP broadcast discovery (**Discover** button); manual IP entry always works
- Dark, resizable UI; the Swing thread never touches the network

## Architecture

```mermaid
flowchart LR
    subgraph Client PC
        GUI[ChatGUI<br/>Swing] --> CC[ChatClient<br/>state, commands, history]
        CC --> CONN[ClientConnection]
        CONN --> RX[MessageReceiver]
        CONN --> TX[MessageSender]
        CC --> FM1[(data/history)]
    end
    subgraph Server PC
        ACC[ChatServer<br/>accept loop + thread pool] --> CH[ClientHandler<br/>one per client]
        CH --> SM[ServerManager<br/>ConcurrentHashMap users]
        SGUI[ServerGUI] --> ACC
        SM --> LOG[(data/logs)]
    end
    TX -- "TCP, UTF-8 lines" --> CH
    CH -- "TCP, UTF-8 lines" --> RX
    GUI -. "UDP discovery (optional)" .-> ACC
```

Each `ClientHandler` reads on its own pool thread and writes through a bounded queue, so one slow client cannot block others. Joins, leaves and broadcasts are serialised under one lock in `ServerManager`, so every client sees the same message order.

### Protocol

One message per line, UTF-8: `TYPE|field|field|...`. Inside fields `\`, `|`, LF and CR are escaped as `\\`, `\p`, `\n`, `\r`, so any text (spaces, punctuation, pipes, Unicode) is safe. Lines over 8192 chars, unknown types and bad escapes are rejected safely. Types: `JOIN, JOIN_SUCCESS, JOIN_FAILED, CHAT, PRIVATE, USER_LIST, USER_JOINED, USER_LEFT, SYSTEM, DISCONNECT, ERROR` plus `PING/PONG` heartbeat. Field layouts are documented in `src/common/MessageType.java`. `JOIN` carries a protocol version, so the format can be extended later.

## Technologies

Java 17+, `Socket`/`ServerSocket`, `ExecutorService`, Swing, `java.nio.file`, `java.time`, `NetworkInterface`, `DatagramSocket`. Nothing else.

## Project structure

```
LANChat/
├── src/
│   ├── common/   Message, MessageType, ProtocolParser, ProtocolException
│   ├── server/   ChatServer, ClientHandler, ServerManager, ServerListener, ServerGUI
│   ├── client/   ChatClient, ClientConnection, MessageReceiver, MessageSender,
│   │             ConnectionState, ChatClientListener, ChatGUI
│   ├── model/    User, ChatMessage
│   └── utils/    FileManager, NetworkUtils, DateTimeUtils, Discovery, Theme
├── tests/        LanChatTests.java (automated, headless)
├── data/         history/  logs/   (created automatically)
├── screenshots/
├── compile.ps1  run-server.ps1  run-client.ps1  run-tests.ps1
├── README.md  TESTING.md
```

## Prerequisites

JDK 17 or newer (`javac -version`). Windows 10/11 is the primary target; macOS/Linux work too.

## Compile and run

PowerShell scripts (from the project folder):

```powershell
.\compile.ps1        # javac -> out\
.\run-server.ps1     # server dashboard
.\run-client.ps1     # client (run again for more clients)
.\run-tests.ps1      # automated tests
```

Equivalent terminal commands:

```powershell
javac -encoding UTF-8 -d out (Get-ChildItem -Recurse src,tests -Filter *.java).FullName
java -cp out server.ServerGUI
java -cp out client.ChatGUI
java -cp out tests.LanChatTests
java -cp out server.ChatServer 5000      # optional: headless server
```

macOS/Linux: `javac -encoding UTF-8 -d out $(find src tests -name '*.java')`, then the same `java` commands.

Run everything from the project root: `data/` is relative to the working directory.

## Server setup

1. Run `run-server.ps1`, keep port `5000` (or choose another), click **Start Server**.
2. The **Connection address** card lists this computer's IPv4 addresses. Select the LAN one (usually `192.168.x.x` or `10.x.x.x`) and click **Copy**.

## Client setup and LAN connection

1. Run `run-client.ps1` on another computer on the same Wi-Fi/Ethernet.
2. Enter the server's **private LAN IPv4 address** and port, choose a username, click **Connect** — or click **Discover** to find the server automatically.
3. `localhost`/`127.0.0.1` only works when client and server are on the **same** computer.

Find the server's IPv4 address with `ipconfig` (look for **IPv4 Address** under your active Wi-Fi/Ethernet adapter).

### Windows Firewall

The server computer must allow inbound TCP on the chosen port (and UDP 45678 for Discover). The first time Java runs the server, Windows asks — tick **Private networks**. Or, in an Administrator PowerShell:

```powershell
New-NetFirewallRule -DisplayName "LAN Chat" -Direction Inbound -Protocol TCP -LocalPort 5000 -Action Allow -Profile Private
New-NetFirewallRule -DisplayName "LAN Chat Discovery" -Direction Inbound -Protocol UDP -LocalPort 45678 -Action Allow -Profile Private
```

If connections fail: confirm both PCs are on the same network (not guest Wi-Fi with client isolation), the Wi-Fi profile is **Private**, and `Test-NetConnection <server-ip> -Port 5000` succeeds.

## Commands

`/msg <user> <text>` (aliases `/w`, `/pm`) · `/users` · `/help` · start with `//` to send a leading slash.

## Testing

`run-tests.ps1` runs 138 automated checks over real sockets (protocol, validation, duplicates, global/private chat, Unicode, malformed input, 15 concurrent clients with identical ordering, abrupt disconnects, shutdown/restart, auto-reconnect, history, discovery). The two-computer test must be done by hand — see **[TESTING.md](TESTING.md)**.

## Limitations

- No encryption or real authentication; usernames can be impersonated after the owner disconnects.
- Text only (no files/images); no message delivery guarantee across a dropped connection (not queued or resent).
- History is per computer and per username; sender names are stored as received.
- Discovery uses UDP broadcast, which some networks block; use manual IP then.
- Single chat room; at most 50 simultaneous connections.

## Future improvements

TLS and password/token login, multiple rooms, file transfer, typing indicators, message delivery acknowledgements, saved connection settings, server-side kick/ban.
