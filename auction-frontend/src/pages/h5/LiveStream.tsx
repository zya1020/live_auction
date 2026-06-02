/**
 * LiveStream — H5 直播间视频播放器（决策 10）
 *
 * 设计要点：
 * - `<video autoPlay loop muted playsInline>`：iOS Safari 必须有 `playsInline`
 *   才不会全屏弹起；`muted` 是浏览器自动播放策略的硬性要求。
 * - 占位 mp4 路径 `/livestream/demo.mp4`：开发期可先放一个本地小文件。
 * - 真实流媒体地址在 `auction.liveStreamUrl`（后端 `AuctionResponse`）。
 *   协议可以是 HLS（m3u8） / DASH / 直接 mp4，浏览器原生 `<video>` 对 mp4
 *   支持最好；HLS 在 Safari 天然支持、其它浏览器需 hls.js。
 *   现阶段仅做 mp4 直连。
 * - `objectFit: cover` 防止视频比例与容器不一致时留黑边。
 */
export interface LiveStreamProps {
  /** 可选；为空时回退到 `/livestream/demo.mp4` 占位视频。 */
  url?: string | null;
}

export function LiveStream({ url }: LiveStreamProps) {
  const src = url && url.length > 0 ? url : '/livestream/demo.mp4';
  return (
    <video
      src={src}
      autoPlay
      loop
      muted
      playsInline
      // 内联样式避免引入 css-in-js 依赖；H5 主要靠这套基础排版。
      style={{
        width: '100%',
        maxHeight: '40vh',
        objectFit: 'cover',
        backgroundColor: '#000',
        display: 'block',
      }}
    />
  );
}

export default LiveStream;
