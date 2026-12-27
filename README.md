# <img src="web/public/icon-192.png" alt="" width="40" align="top"> CamSquirrel

**Your security cameras, recorded on your own computer.**

CamSquirrel records your IP cameras without a subscription and without the cloud of a camera maker. You watch them live, find
what happened, and keep an encrypted copy somewhere else, in case the computer is stolen or breaks.

> **Early version.** CamSquirrel works, but it is young, and things can still change. Do not make it your only protection.

## What it does

- **Live view** of all your cameras on one page, in the browser of a computer or a phone.
- **Recording** all the time, or only when something moves.
- **Motion search**: see each motion of a day with its photos, and play the recordings of all cameras at that moment. Draw
  zones to ignore the street or a tree.
- **People, pets and cars**: CamSquirrel recognizes them, so you can look only for people.
- **A copy away from home**, on Amazon S3 or a compatible storage. The page shows what it costs, with an estimate for Amazon.
- **Several users**: you choose which cameras each person can see. A new user only scans a QR code.

## Your privacy

- **Your videos stay with you.** There is no CamSquirrel account and no CamSquirrel server. The program sends no statistics
  and does not look for updates. It connects only to your cameras, to the devices in your network, and to the storage that you choose.
- **The recognition runs on your computer.** No picture leaves it for that.
- **The remote copy is encrypted before it leaves your computer.** The storage provider cannot watch your videos. Save your recovery
  code: without it, nobody can read this copy after the loss of your computer, not even you.
- **You can check all of this.** That is why the source code is public.

Two things to know:

- The recordings on your own computer are not encrypted.
- The connection between your browser and CamSquirrel is not encrypted yet. Use it only in your home network, and **do not open
  it to the internet**.

## What you need

- A PC (64-bit) that stays on, with Windows 10 or 11, Ubuntu 22.04, Debian 11, or newer.
- Cameras that offer an RTSP stream.
- Optional: an account at Amazon S3 or a compatible storage.

**[Download CamSquirrel](https://github.com/cdandoy/camsquirrel/releases/latest)** for Windows or Linux. The same page explains how to install it.

The [technical notes](docs/development.md) explain how it works and how to build it.

## License

You can read, use, change and share CamSquirrel for free for any **noncommercial** purpose, for example at home. You cannot sell it
or use it in a business. These are the terms of the [PolyForm Noncommercial License 1.0.0](LICENSE.md), which has the
exact rules.

CamSquirrel comes with programs and libraries of others, which have [their own licenses](server/installer/licenses.txt).

CamSquirrel is a personal project. You can report a problem in the issues, but I do not accept code contributions.
