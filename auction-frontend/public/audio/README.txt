Live Auction 音效占位说明
============================

本目录用于存放 6 个直播间的反馈音效 mp3 文件。AudioManager 会按以下文件名加载：

  - bid.mp3     出价成功（"领先！" 时播放）
  - outbid.mp3  被反超（"被超越！" 时播放）
  - tick.mp3    倒计时心跳（预留，本期未使用）
  - extend.mp3  时间延长
  - win.mp3     拍卖结束但我不是赢家（预留）
  - sold.mp3    成交（"🎉 成交！" 时播放）

开发期占位
----------
1) 占位文件可以是 0 字节；Howler 在加载失败时只会打 console.warn（见 AudioManager.ts
   onloaderror），不会让 UI 崩溃。
2) 如果希望有真实音效：
   - 文件 ≤ 100KB 即可；
   - 复制任何许可的免费短音效（如 freesound.org）并按上述命名；
   - 重新 `pnpm dev` 即可。

iOS Safari 注意
----------------
音频自动播放受浏览器策略约束，必须先有用户手势。LiveRoomPage 会在第一次出价
时调用 `audioManager.unmuteOnUserGesture()` 解锁音频上下文。
