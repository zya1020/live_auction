Drop a 1MB mp4 here named `demo.mp4` for the LiveRoomPage placeholder.

Why this exists:
- The H5 LiveRoomPage (Task 4.3) plays /livestream/demo.mp4 as a fallback
  when an auction has no `liveStreamUrl`.
- A short (3-5s), small (~1MB), muted/loopable mp4 is the recommended
  placeholder so the page renders something during dev/smoke tests.

Suggested sources (free, ~1MB, 5s loop):
- https://test-videos.co.uk/bigbuckbunny/mp4-h264 (1MB sample)
- https://sample-videos.com/video123/mp4/240/big_buck_bunny_240p_1mb.mp4
- Generate locally with ffmpeg:
    ffmpeg -f lavfi -i testsrc=duration=5:size=320x240:rate=15 \
           -c:v libx264 -pix_fmt yuv420p -movflags +faststart demo.mp4

The Vite dev server will serve any file in `public/` from the site root,
so once the file is named `demo.mp4` and dropped here, the
LiveStream component picks it up at `/livestream/demo.mp4`.
