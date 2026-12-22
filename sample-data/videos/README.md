# Test videos

| File | What it is |
|---|---|
| `no-person.mp4` | 8 seconds of a drawn, empty room. Made with the command below. |
| `person.mp4` | **Not filmed yet.** Needed by steps 6 and 7. |

## Filming `person.mp4`

- Film someone who has agreed to be in this public repo.
- 10 to 20 seconds, 640 x 480 or larger, camera still, at about 2 metres height.
- The person walks into the room, crosses it and leaves.
- Don't show the outside of a real home, post, screens or family photos.

## Remaking `no-person.mp4`

```sh
ffmpeg -y -f lavfi -i "color=c=0xd8d2c4:s=640x480:r=15:d=8" \
  -vf "drawbox=y=330:w=640:h=150:color=0x8a6a4a:t=fill,drawbox=x=80:y=110:w=110:h=220:color=0x6b4a30:t=fill,drawbox=x=360:y=100:w=170:h=110:color=0x9fc3df:t=fill" \
  -c:v libx264 -pix_fmt yuv420p sample-data/videos/no-person.mp4
```
