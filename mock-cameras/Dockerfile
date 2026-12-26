# Three simulated cameras and the page that controls them, see server.mjs. Only for the development.
FROM bluenviron/mediamtx:1.23.0-ffmpeg
RUN apk add --no-cache nodejs font-dejavu
WORKDIR /pictures
# The same pictures as in server/build.gradle: the recognition finds a person, a dog and a car on them.
ADD --checksum=sha256:cdcbab947e46110fc2b77784ac54ddbbab2640f1e44cb5e91fc8984a9793a7d1 https://raw.githubusercontent.com/pjreddie/darknet/master/data/person.jpg person.jpg
ADD --checksum=sha256:5a9522051c3cec2bbd2f6323fccba32e8fbf3ddcc2b3e2fd46b04c720bc6f866 https://raw.githubusercontent.com/Megvii-BaseDetection/YOLOX/0.1.1rc0/assets/dog.jpg dog.jpg
# Raw pictures, because Node cannot read others. The box hides a dog next to the person. The sizes are also in server.mjs.
RUN set -e; raw="-frames:v 1 -pix_fmt yuv420p -f rawvideo -loglevel error"; \
    ffmpeg -i person.jpg -vf crop=124:316:168:80,drawbox=x=0:y=170:w=30:h=115:color=0xb39c6c:t=fill,scale=172:440 $raw person.yuv; \
    ffmpeg -i dog.jpg -vf crop=210:350:118:205,scale=216:360 $raw dog.yuv; \
    ffmpeg -i dog.jpg -vf crop=232:104:464:70,scale=560:252 $raw car.yuv; \
    ffmpeg -f lavfi -i color=red:s=120x120 $raw object.yuv; \
    n=1; for color in 0x35505c 0x5a4a63 0x4f5b3a; do \
      ffmpeg -f lavfi -i color=$color:s=1280x720 -vf "drawbox=y=470:h=250:color=black@0.3:t=fill,drawtext=fontfile=/usr/share/fonts/dejavu/DejaVuSans.ttf:text='Camera $n':fontsize=72:fontcolor=white@0.6:x=(w-tw)/2:y=130" $raw camera$n.yuv; \
      n=$((n + 1)); \
    done
# Compose mounts this folder over it, so that a change needs only a restart.
COPY server.mjs index.html /app/
ENTRYPOINT ["node", "/app/server.mjs"]
