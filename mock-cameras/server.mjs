// The simulated cameras /stream1 to /stream3, and the page that controls them. Each camera shows a still picture until
// someone turns a movement on. MediaMTX serves the streams; one FFmpeg per camera encodes the pictures that come from here.
import { spawn } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';

const WIDTH = 1280, HEIGHT = 720, FPS = 15, SOUND_RATE = 8000;
const SPEED = 200; // Pixels per second
const GROUND = 640;
const MAX_WAITING = 10 * WIDTH * HEIGHT * 1.5;
const read = (name) => readFileSync(`/pictures/${name}.yuv`);
const SPRITES = {
  OBJECT: { width: 120, height: 120, picture: read('object') },
  PERSON: { width: 172, height: 440, picture: read('person') },
  DOG: { width: 216, height: 360, picture: read('dog') },
  CAR: { width: 560, height: 252, picture: read('car') },
};

/** Copies the sprite into the picture. All numbers are even: the colors have half the resolution. */
function draw(frame, sprite, x, y) {
  let from = 0, to = 0;
  for (const part of [1, 2, 2]) {
    const width = sprite.width / part, height = sprite.height / part, line = WIDTH / part;
    for (let row = 0; row < height; row++) {
      sprite.picture.copy(frame, to + (y / part + row) * line + x / part, from + row * width, from + (row + 1) * width);
    }
    from += width * height;
    to += line * (HEIGHT / part);
  }
}

class Camera {
  online = true;
  movement = null;
  /** Epoch milliseconds. null: until someone stops it. */
  until = null;
  #ffmpeg;
  #movedFrames = 0;

  constructor(id) {
    this.id = id;
    this.still = read(`camera${id}`);
    this.#start();
  }

  #start() {
    const ffmpeg = spawn('ffmpeg', ['-nostdin', '-loglevel', 'warning',
      '-f', 'rawvideo', '-pix_fmt', 'yuv420p', '-video_size', `${WIDTH}x${HEIGHT}`, '-framerate', String(FPS), '-i', 'pipe:0',
      '-f', 's16le', '-ar', String(SOUND_RATE), '-ac', '1', '-i', 'pipe:3',
      '-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency', '-g', String(2 * FPS), '-b:v', '1000k',
      '-c:a', 'pcm_alaw', '-f', 'rtsp', '-rtsp_transport', 'tcp', `rtsp://127.0.0.1:8554/stream${this.id}`],
    { stdio: ['pipe', 'inherit', 'inherit', 'pipe'] });
    this.#ffmpeg = ffmpeg;
    const [video, , , sound] = ffmpeg.stdio;
    let count = 0, samples = 0, started = Date.now();
    const timer = setInterval(() => {
      let due = Math.floor((Date.now() - started) * FPS / 1000) - count;
      if (due > 2 * FPS || video.writableLength > MAX_WAITING) {
        // The computer slept, or it is too slow: go on from now.
        started = Date.now() - count * 1000 / FPS;
        return;
      }
      while (due-- > 0) {
        count++;
        video.write(this.#picture());
        const chunk = Buffer.alloc((Math.floor(count * SOUND_RATE / FPS) - samples) * 2);
        // A quiet tone while something moves, another one for each camera.
        if (this.movement) for (let i = 0; i < chunk.length / 2; i++) chunk.writeInt16LE(Math.round(3000 * Math.sin(2 * Math.PI * (330 + 110 * this.id) * (samples + i) / SOUND_RATE)), i * 2);
        samples += chunk.length / 2;
        sound.write(chunk);
      }
    }, 1000 / FPS);
    const end = () => {
      clearInterval(timer);
      if (this.#ffmpeg !== ffmpeg) return;
      this.#ffmpeg = undefined;
      setTimeout(() => { if (this.online && !this.#ffmpeg) this.#start(); }, 1000);
    };
    // The end of FFmpeg also closes the pipes.
    video.on('error', () => {});
    sound.on('error', () => {});
    ffmpeg.on('error', (e) => { console.error(e.message); end(); });
    ffmpeg.on('exit', end);
  }

  #picture() {
    if (this.until && Date.now() >= this.until) this.movement = this.until = null;
    if (!this.movement) {
      this.#movedFrames = 0;
      return this.still;
    }
    const sprite = SPRITES[this.movement];
    const way = WIDTH - sprite.width;
    const position = this.#movedFrames++ * SPEED / FPS % (2 * way); // There and back
    const x = Math.floor((position < way ? position : 2 * way - position) / 2) * 2;
    const frame = Buffer.from(this.still);
    draw(frame, sprite, x, GROUND - sprite.height);
    return frame;
  }

  set({ online = this.online, movement, seconds = null }) {
    if (movement !== undefined) {
      this.movement = movement;
      this.until = movement && seconds ? Date.now() + seconds * 1000 : null;
    }
    this.online = online;
    if (online && !this.#ffmpeg) this.#start();
    if (!online) {
      const ffmpeg = this.#ffmpeg;
      this.#ffmpeg = undefined;
      ffmpeg?.kill('SIGKILL');
    }
  }

  get view() {
    return { id: this.id, online: this.online, movement: this.movement, secondsLeft: this.until && Math.max(0, Math.ceil((this.until - Date.now()) / 1000)) };
  }
}

function checked(input) {
  const { online, movement, seconds } = input ?? {};
  if (online !== undefined && typeof online !== 'boolean') throw new Error('online: true or false');
  if (movement !== undefined && movement !== null && !Object.hasOwn(SPRITES, movement)) throw new Error(`movement: null, ${Object.keys(SPRITES).join(', ')}`);
  if (seconds !== undefined && seconds !== null && !(Number.isInteger(seconds) && seconds > 0 && seconds <= 3600)) throw new Error('seconds: 1 to 3600, or null');
  return { online, movement, seconds };
}

const media = spawn('/mediamtx', ['/mediamtx.yml'], { stdio: 'inherit' });
media.on('exit', (code) => process.exit(code ?? 1));
for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => process.exit(0));

const cameras = [1, 2, 3].map((id) => new Camera(id));

createServer(async (request, response) => {
  const answer = (status, body, type = 'application/json') => response.writeHead(status, { 'Content-Type': type }).end(type === 'application/json' ? JSON.stringify(body) : body);
  try {
    if (request.method === 'GET' && request.url === '/') return answer(200, readFileSync(new URL('index.html', import.meta.url)), 'text/html; charset=utf-8');
    if (request.method === 'GET' && request.url === '/api/cameras') return answer(200, cameras.map((c) => c.view));
    const id = /^\/api\/cameras\/(\d+|all)$/.exec(request.url)?.[1];
    const chosen = cameras.filter((c) => id === 'all' || String(c.id) === id);
    if (request.method !== 'PUT' || !chosen.length) return answer(404, { message: 'Not found' });
    // Another web page cannot send this type without a permission from here.
    if (request.headers['content-type'] !== 'application/json') return answer(415, { message: 'Send application/json' });
    let text = '';
    for await (const part of request) text += part;
    const change = checked(JSON.parse(text));
    for (const camera of chosen) camera.set(change);
    answer(200, cameras.map((c) => c.view));
  } catch (e) {
    answer(400, { message: e.message });
  }
}).listen(8080);
