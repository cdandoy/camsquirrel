# CamSquirrel: technical notes

How CamSquirrel works, how to build it and how to configure it. For an overview, see the [README](../README.md).

## Users

- The first person who opens the page creates the first account, an administrator. From another
  computer, this needs a code from a file in the data folder.
- An administrator adds others on the page Settings, tab **Users**: by hand, or with a QR code. The new user scans it,
  with the app or the camera of the phone, and chooses a name and a password. The administrator chooses what the new
  user can see.
- **Your own phone:** on the page Settings, tab **Profile**, "Show QR code" asks for your password and shows a QR code. "Scan QR
  code" in the app then signs the phone in as you. The code works one time, for 2 minutes.
- After each wrong password there is a pause (1 s, 3 s, 9 s, 27 s). The fifth one locks the account. An
  administrator unlocks it there; a new password also unlocks it.
- A browser stays signed in, also after it closes, until 90 days without use. To change something (settings,
  cameras, users), an administrator must have entered the password in this browser in the last 60 minutes.
- **Forgotten password:** an administrator shows a QR code for a new one (tab Users, key icon). Without
  an administrator, use "Forgot your password?" on the login page. The server writes a code to
  `access-code.txt` in the data folder, valid for 15 minutes.

## How it works

- `server/`: Micronaut (Java 25). It starts MediaMTX as a child process, indexes the segments in SQLite,
  uploads them, applies the retention and serves the playback as HLS.
- `mobile/`: the app for phones, see below.
- `web/`: React + Vite + Tailwind. Live view over WebRTC, playback with hls.js.
  A click on a camera shows only this one, on the full screen, with a time bar to go back: `components/CameraBar.tsx`. The bar
  asks `/api/cameras/{id}/recorded` where there is something to play, and the playback skips the holes. The button **Download**
  (key D) changes the bar to choose a range of at most 10 minutes: `/api/cameras/{id}/video.mp4` makes the file. The playback of a motion
  shows all cameras at `/motion/play`, and its address also has the motion and the photo to return to.
- MediaMTX pulls the RTSP streams, writes fMP4 segments of about 10 s and serves the live view. It calls
  the server when a segment is complete.
- A local file is never deleted before its upload has succeeded.

## Run it

You need JDK 25, Node, pnpm, Docker, and `curl` on the path.

```bash
docker compose up -d               # S3 test store
cd server && ./gradlew run         # downloads MediaMTX the first time
cd web && pnpm install && pnpm dev # in another terminal
```

Open http://127.0.0.1:5480.

The S3 test store has a web interface at http://127.0.0.1:8485/ui. Sign in with the access key and the
secret key of `server/src/main/resources/application-dev.yml`.

### Several stacks at the same time

To work on two tasks at once, give each its own Git worktree and copy `.env.example` to `.env` there. This file sets the
ports, the data folder, the name of the containers and the cookie, so that the stacks share nothing. Without it, the ports above apply.

```bash
git worktree add -b ws1 ../camsquirrel_ws1 origin/main
```

For the second worktree, replace `ws1` by `ws2` and each port `31xx` by `32xx`.

## Mobile app

`mobile/` is a React Native app (Expo) for Android and iOS. Sign in, watch the cameras live, and see the motions of a day with their
photos and recordings. Live shows all cameras, as large as possible in portrait and in landscape (`autoLayout.ts`, as on the web page). A touch on a camera
shows only this one, with a time bar to go back: a swipe shows the next one at the same time, and two fingers zoom. `playback.ts` tells the player what to play.
It uses the same API as the web page. The connection is not encrypted yet, so it is only for your own network.

You need the Android SDK (`ANDROID_HOME`) and JDK 21 (`JAVA_HOME`). Expo Go does not work, because WebRTC is native code.

```bash
cd mobile && pnpm install
pnpm android                       # builds the app, installs it on the emulator or phone, and starts it
pnpm start                         # later: only the development server
```

On the Android emulator, the address of this computer is `10.0.2.2`. The folder `mobile/android` is generated: change
`app.json` or `plugins/` instead.

## The installers

`cd server && ./gradlew installer` makes the installer for the system it runs on, in `server/build/installer`:
`CamSquirrel-Setup-<version>.exe` on Windows, `camsquirrel_<version>_amd64.deb` on Linux. It needs a JDK 25, Node with
pnpm, and an internet connection for the first build. The version is `appVersion` in `build.gradle`.
On GitHub, the workflow **Build** makes both when it is started by hand.

### Windows

- The installer contains Java, MediaMTX, FFmpeg (LGPL build), the Visual C++ runtime and the recognition model: nothing else is necessary on the PC.
- It installs for the current user in `%LOCALAPPDATA%\Programs\CamSquirrel`. Only the firewall rule needs an administrator.
- CamSquirrel starts when this user signs in to Windows, and shows an icon next to the clock. **Before the sign-in, nothing is
  recorded.** The page is at http://127.0.0.1:5480, also for the phones in the network.
- A new installer updates the old version. The uninstaller does not delete the data folder.

### Linux

- The package is for Debian 11, Ubuntu 22.04 and newer, and systems based on them, on a 64-bit PC (not ARM). It installs in `/opt/camsquirrel`.
- **CamSquirrel** in the menu starts it and opens the page. "Quit" is in the menu of this entry, because many desktops show no icon next to the clock.
- To start it at each sign-in: `systemctl --user enable --now camsquirrel`. To record also before the sign-in, for example on a server:
  `sudo loginctl enable-linger $USER`.
- With a firewall, the other devices need the ports 5480 (TCP) and 8483 (UDP): `sudo ufw allow 5480/tcp && sudo ufw allow 8483/udp`.
- An update stops CamSquirrel. The service starts again by itself; without the service, start it again from the menu.
- The removal does not delete the data folder.

### Both

- The logs are in `logs` in the data folder.
- The installed application and the development server use the same data folder. Only one of them can run at a time.

## The data folder

The database (`camsquirrel.db`, SQLite), the keys, the recordings and the photos are in one folder:

- Windows: `%LOCALAPPDATA%\CamSquirrel`
- macOS: `~/Library/Application Support/CamSquirrel`
- Linux: `$XDG_DATA_HOME/camsquirrel`, or `~/.local/share/camsquirrel`

To use another folder, set `camsquirrel.data-dir` or the environment variable `CAMSQUIRREL_DATA_DIR`. To move the data, stop
the server and move the whole folder.

## Cameras

Add and remove cameras on the page **Cameras**. The name of a camera opens its settings and its motion zones. **Test** in the form tries the address, the login and the streams. The database keeps them, with encrypted passwords.
The key is `secret.key` in the data folder: a backup needs both files.

If you remove a camera, the server also deletes all its recordings, on the local disk and on S3.

For a Tapo camera, create the account in the Tapo app: Device Settings > Advanced Settings > Camera
Account. If the camera refuses a correct login, restart the camera. Some doorbells need wired
power and an always-on mode.

A refused login is tried again after 1 minute, then 2, 4 ... up to 30, because cameras can block an
account after many failures.

### Motion detection

On Windows, `gradlew run` downloads FFmpeg. On other systems, the server needs `ffmpeg` in the `PATH`, or its location in `camsquirrel.motion.ffmpeg`. For each camera, FFmpeg
decodes the low-quality stream (`/stream2` on a Tapo camera) to 5 small grey pictures per second. The server compares
them with a background that it learns, and saves each motion as an event (page **Motion**). A click on an event plays
the recordings of all cameras at the same time.

A camera can have **motion zones**: polygons over the picture, on the page of the camera. Then only motion inside them counts.
Without a zone, the whole picture counts. The zones apply without an interruption of the recording.

A camera keeps only the recordings with motion and 10 s before and after it (`camsquirrel.motion.margin`), or all of
them. A recording without motion stays on the local disk for one hour (page Settings) and is never uploaded. If the detection did not work during a
recording, the server keeps it.

The server also takes a photo at the start of each motion, and then one each 10 s (`camsquirrel.motion.photo-interval`).
The photos come from the recording, 1280 pixels wide. They are on the local disk, in `photos` in the data folder, and stay as long
as the event. The rules for the uploads can also send them to the remote storage.

### People, pets and cars

The server looks for people, pets (cats and dogs) and cars, and the page **Motion** can show only one of them. It looks at
each photo, and at one picture per second between them (page Settings, tab **Motion**). A picture that shows something new
becomes a photo.
This runs on the computer itself: the recognition sends no photo anywhere. The model is [YOLOX-S](https://github.com/Megvii-BaseDetection/YOLOX)
(Apache License 2.0), with ONNX Runtime. Gradle downloads it for the development; otherwise set its file in
`camsquirrel.recognition.model`. Without the file, nothing is recognized.

### Cameras in the configuration file

`camsquirrel.local.yml` in the root folder can also define cameras. Git ignores this file. The server
copies each camera to the database one time. After that, a change in the file has no effect.

```yaml
camsquirrel:
  cameras:
    garage:                 # id: a-z, 0-9 and '-'
      name: Garage
      host: 192.168.1.50
      username: my-camera-account
      password: "my-camera-password"
```

## Remote storage

Configure S3 or a compatible store on the page Settings, tab **Remote storage**. The secret key is stored encrypted.

- In place of an access key, choose an AWS profile. The server reads `~/.aws/config` and `credentials` of the user that
  runs it. A profile with `credential_process` gives temporary credentials, for example with IAM Roles Anywhere:
  `credential_process = aws_signing_helper credential-process --certificate ... --private-key ... --trust-anchor-arn ...
  --profile-arn ... --role-arn ...`. A profile that needs a sign-in in the browser (SSO) does not work directly.
- Turned off, new recordings stay on the local disk only. Those in the store can be played until their retention ends.
- The page estimates the cost, only for AWS: the uploads of a day, and the storage of its recordings until their retention
  ends, with the prices of S3 Standard in `web/src/cost.ts`.
- With another endpoint, bucket or folder, the recordings that are still on the local disk are uploaded there. The server
  forgets the others, and deletes nothing at the old place.

### What to upload

By default, each recording that is kept. The page Settings, tab Remote storage, can change that for new footage:

- **Video**, and with an option also all photos, or **Photos only**: for each camera at most one every 2 to 60 s, also between
  two motions. The first photo of a motion with a person is always uploaded. For an interval shorter than 10 s, the server also takes the photos more often.
- **Only when a person is detected:** the recordings of a motion with a person, with the margin before and after it, and its
  photos. The rest stays on the local disk. The upload waits until a person is found, or until the motion has ended and is analyzed.
- In doubt, the footage is uploaded: without the recognition model, after an error, for a motion without any photo, without
  a result after one hour, and when the motion detection was off.

### Encryption and recovery

The server encrypts each recording before the upload (AES-256-GCM). Each installation creates its own key at its first
start, in `encryption.keys` in the data folder. The local recordings are not encrypted.

- **Save the recovery code** (Settings, tab Remote storage, button **Backup**): it is a copy of the key. Without the key, nobody can read the
  recordings in the store.
- After the loss of a computer, choose **Restore from a lost computer** on the new installation, after the first account. It
  asks for the bucket, the code and the camera passwords. Do this before you add cameras, or they can appear twice. It
  finds the recordings, the uploaded photos, the motions and the cameras again, but not the users and the camera passwords.
- The code stays the same after a restore. The key of the new installation is kept only if it has encrypted something.
- The names of the objects are not encrypted. They show the camera ids and the times, and tell a restore all it needs:
  `install-<key id>/<camera>/<day>/<start>_<duration>_<header size>_<sound>_<m: motion, n: none>.csq`.
  A photo is `.../p<time>_<start of the motion>_<things>.csq`. What it shows is hidden with the key.
- To get a normal video file, use the download button on the page Motion, or **Download** when one camera is on the full screen.

### Object Lock

An option for a bucket with S3 Object Lock, which AWS turns on together with versioning. Each new recording is then locked
in compliance mode until the end of its retention: nobody can delete it earlier, not even the owner of the account.

- The server deletes the recordings when the lock ends. For that, its login needs `s3:GetBucketVersioning`,
  `s3:ListBucketVersions` and `s3:DeleteObjectVersion`. Without them, add a lifecycle rule to the bucket that expires the objects and their old versions.
- A longer retention does not change the locks of older recordings. A shorter one cannot.

## Simulated cameras

`docker compose --profile simulated up -d` starts three cameras without any hardware: `rtsp://127.0.0.1:8486/stream1` to `/stream3`. Add them
on the page Cameras like all others (`CAMSQUIRREL_SIMULATED_CAMERA_PORT` changes the port). Each camera records about 1 GB per day, more with movement.

In a folder with its own `.env`, `node mock-cameras/test-environment.mjs` makes a test environment from a new installation: an account and two of
these cameras. The backend must run. The name and the password are in that file.

The cameras show a still picture. The page http://127.0.0.1:8487 (`CAMSQUIRREL_SIMULATED_CAMERA_PAGE_PORT`) makes each one move, for some
seconds or until you stop it, or takes it offline. A person, a dog and a car are recognized; an object is only a motion. A test can do the same:

```bash
curl -X PUT -H 'Content-Type: application/json' http://127.0.0.1:8487/api/cameras/1 --data '{"movement":"PERSON","seconds":10}'
curl -X PUT -H 'Content-Type: application/json' http://127.0.0.1:8487/api/cameras/all --data '{"online":false}'
```

The code is in `mock-cameras/`. After a change, use `docker compose restart camera`, or `docker compose up -d --build camera` for the pictures.

## Settings

| Property | Default |
|---|---|
| `camsquirrel.recording.segment-duration` | `10s` |
| `camsquirrel.recording.full-retention` | `1h`, until it is changed on the page Settings |
| `camsquirrel.recording.local-retention` | `7d`, until it is changed on the page Settings |
| `camsquirrel.recording.remote-retention` | `30d`, until it is changed on the page Settings |
| `camsquirrel.s3.*` | see `application-dev.yml`; used until the remote storage is saved on the page Settings |
| `camsquirrel.recognition.model` | the YOLOX model; without it, nothing is recognized |
| `camsquirrel.recognition.min-score` | `0.4`; a higher value finds less, with fewer mistakes |

## Known limits

- G.711 sound arrives as PCM, which browsers refuse. FFmpeg converts it to FLAC when a file is complete, before the upload. Older files with PCM are converted during playback. The app asks for AAC (`playlist.m3u8?aac=true`): after a jump, the FLAC decoder of Android reports errors for all the sound that follows.
- Without "Record sound", the sound is removed from each file when it is complete, before the upload. Until then (10 s), it is on the local disk.
- There is no limit on the disk space that a long S3 outage can use.
- The recognition also finds what does not move, such as a parked car.
- The recognition does not work on a Mac with an Intel processor.
- Only tested on Windows.
