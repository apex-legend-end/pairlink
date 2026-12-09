# How the phone and the Mac talk (for the curious)

You don't need this to use Pairlink. It is here so the design can be checked and changed later.

## The short version

* The **Mac** listens on port **48620** and announces itself on the home network as `_pairlink._tcp` (Bonjour).
* The **phone** finds it (or uses the last address that worked, or one typed in by hand) and opens a WebSocket: `ws://<mac>:48620/`.
* Nothing goes through the internet. Everything after the first two messages is encrypted.

## Pairing code

The Mac makes 10 random bytes once and shows them as 16 letters and digits (`ABCD-EFGH-IJKL-MNOP`, base32, alphabet `A-Z` then `2-7`). You type it into the phone once. Both sides keep it. It never travels over the network.

## Connecting (the handshake)

1. Phone sends (plain text): `{"t":"hello","v":1,"cn":"<base64 of 16 random bytes>"}`
2. Mac replies (plain text): `{"t":"hello","v":1,"sn":"<base64 of 16 random bytes>"}`
3. Both work out the same key:
   `key = HKDF-SHA256(secret = pairing bytes, salt = cn || sn, info = "pairlink-session", 32 bytes)`
   Fresh random numbers each time mean a recording of an old connection is useless.
4. Phone sends its first encrypted message, `ready`. If the Mac can open it, the code matched, and the Mac answers with an encrypted `ready_ack`. If it can't, the Mac sends `{"t":"error","reason":"bad_code"}` and hangs up, and the phone says the code doesn't match.

## Encrypted messages

Every message after the hello is one binary WebSocket frame:

`nonce (12 bytes) || AES-256-GCM ciphertext || tag (16 bytes)`

The "associated data" is the direction: `p2m` for phone to Mac, `m2p` for Mac to phone, so a message can't be bounced back to its sender. The inside is JSON with a `"t"` field naming the kind of message.

### Test values (both apps check these)

```
code        ABCD-EFGH-IJKL-MNOP
secret      00443214c74254b635cf
cn          0102030405060708090a0b0c0d0e0f10
sn          1112131415161718191a1b1c1d1e1f20
key         b5cc4804c73894418254ff8abb422edd7c7707fff3079369729c5784504eeaec
nonce       6465666768696a6b6c6d6e6f
direction   p2m
plaintext   {"t":"ready","device":"SM-A716U1"}
frame       (see mac/Sources/Pairlink/SelfTest.swift)
```

`Pairlink --selftest` on the Mac checks these. The phone's code was checked against the same values.

## Messages

Phone to Mac

| `t` | Fields | Meaning |
|---|---|---|
| `ready` | `device` | First encrypted message |
| `notif` | `id`, `pkg`, `app`, `title`, `text`, `convo`, `ts`, `reply`, `initial?` | A notification on the phone. `reply` says it can be answered. `initial` means it was already showing when the Mac connected. |
| `notif_gone` | `id` | The phone cleared it |
| `battery` | `level`, `charging` | Battery state |
| `clip` | `text` | Clipboard text (phone to Mac) |
| `link` | `url` | A web link to open on the Mac (`http`/`https` only) |
| `sms_threads` | `threads[]` or `error` | List of text conversations |
| `sms_thread` | `id`, `addr`, `name`, `msgs[]` or `error` | One conversation |
| `sms_sent` | `to`, `ok`, `error?` | Result of a send |
| `notice` | `text` | A short message for the user |
| `file_begin` / `file_chunk` / `file_end` | `id`, `name`, `size` / `id`, `seq`, `data` (base64, about 192 KB) / `id` | A file |

Mac to phone

| `t` | Fields | Meaning |
|---|---|---|
| `ready_ack` | `name` | Code accepted |
| `notif_dismiss` | `id` | Clear this notification on the phone |
| `notif_reply` | `id`, `text` | Reply through the notification's reply box |
| `sms_threads_req` / `sms_thread_req` | `id` | Ask for the conversation list / one conversation |
| `sms_send` | `to`, `body` | Send a text |
| `clip` | `text` | Put this on the phone's clipboard |
| `link` | `url` | Show a "tap to open" notice on the phone |
| `file_begin` / `file_chunk` / `file_end` | as above | A file |

## What this does and does not protect

Protects against: other devices on the same Wi-Fi reading or changing the traffic, and replaying old traffic.
Does not protect against: someone who has the pairing code (treat it like a Wi-Fi password), or a phone or Mac that is already compromised. The Mac's name is visible to the Wi-Fi network because it is announced so the phone can find it.
