# Sharing books over Wi-Fi (QR code)

Notia Desktop and Notia Mobile can send documents to each other, and to other phones or computers, over the local Wi-Fi (or a phone hotspot).
A received document goes **directly to the Library**. The Library holds 10 books: when it is full, the person must **remove one book** (chosen from a list, with a confirmation) before the new one is added. Nothing is removed until the new book has arrived complete.

## Using it
- **Phone -> phone**: book Details (⋮) -> *Send over Wi-Fi (QR code)*. On the other phone: Library -> scan button.
- **Phone -> desktop**: desktop Library -> *Share / receive* -> *Receive a book* -> *Show a QR code*. On the phone: book Details -> *Send over Wi-Fi* -> *Send to Notia Desktop* and scan it (or scan it from the Library scan button and pick the book).
- **Desktop -> phone**: desktop Library -> *Share / receive* -> *Send a book* (a library book, or *Choose another file*). On the phone: Library -> scan button.
- **Computer -> computer / phone -> computer without scanning**: paste the link shown under the QR code in *Receive a book*.

Formats: PDF, EPUB, MOBI/AZW and, between phones (or desktop -> phone), also AZW3, PRC, CBZ, DOCX, TXT, HTML. Notia Desktop opens PDF, EPUB, MOBI and AZW only. Limits: 60 MB on the phone, 150 MB on the desktop.
Received books on the desktop are stored in `Documents\Notia Library` (a book received twice is stored once). On first use Windows may ask to allow Notia on private networks: allow it.

## Protocol (same on both sides; token = 32 lowercase hex characters, new for every session, only on the local network)
- Sender: `GET /<token>/info` -> `{"v":1,"name":"Title.pdf","size":123}`; `GET /<token>/book` -> the file (`X-Notia-Name`: percent-encoded name).
- Receiver (desktop only): `POST /<token>/book-inbox`, body = the file, `X-Notia-Name` header -> `200 {"ok":true}`, `400` damaged, `413` too large, `415` type.
- The QR code holds `http://<ip>:<port>/<token>/book` or `.../book-inbox`.

Code: desktop `src-tauri/src/bookxfer.rs` (+ commands in `main.rs`, UI in `src/transfer.js`); mobile `net/BookNet.kt`, `ui/BookShare.kt`.

