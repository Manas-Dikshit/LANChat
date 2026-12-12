# Testing

## Automated (one computer)

```powershell
.\run-tests.ps1
```
Expect `Failed: 0`. Covers checklist items 1–12 (server start, one/many clients, global and private messages, duplicate usernames, user list, clean and abrupt disconnects, server restart, history, spaces/punctuation/Unicode).

## Manual: two computers on the same Wi-Fi/Ethernet (item 13)

Use PC-A (server) and PC-B (client). Both on the same private network.

| # | Step | Expected |
|---|------|----------|
| 1 | PC-A: `ipconfig`, note IPv4 (e.g. 192.168.1.20); `run-server.ps1`, **Start Server** | Status RUNNING; address shown |
| 2 | PC-A: allow TCP 5000 in Windows Firewall (see README) | — |
| 3 | PC-B: `run-client.ps1`, enter `192.168.1.20`, port 5000, username `Rahul`, **Connect** | CONNECTED, green status |
| 4 | PC-A: run a client, connect to `127.0.0.1` as `Manas` | Both see "joined the chat"; both lists show 2 users |
| 5 | Each sends text with spaces, punctuation, `|`, `\`, emoji, Chinese/Arabic text | Appears identically on both |
| 6 | PC-B: `/msg Manas hello` | Only Manas sees it, styled as private |
| 7 | PC-B: connect as `manas` (duplicate) from a 3rd client | Rejected with "already in use" |
| 8 | PC-B: **Discover** (with server running) | Server IP/port auto-filled (may be blocked by some networks) |
| 9 | Unplug PC-B Wi-Fi for ~40 s, reconnect Wi-Fi | PC-B shows RECONNECTING, then CONNECTED; PC-A saw "left" then "joined" |
| 10 | PC-A: **Stop Server**, wait, **Start Server** | Clients show RECONNECTING then reconnect by themselves |
| 11 | Close and reopen PC-B client as `Rahul` | Previous messages appear under "Chat history" |
| 12 | Check `data\history\rahul.txt` and `data\logs\` | Timestamped, readable lines |
