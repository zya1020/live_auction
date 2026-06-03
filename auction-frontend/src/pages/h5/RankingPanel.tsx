/**
 * RankingPanel — 实时出价 Top-N + 我的排名
 *
 * 数据来源：本地累积的出价流（LiveRoomPage 在收到 BID 广播时
 * 维护）。Top 10 总是按"出价金额降序"展示，"我的排名"指向当前
 * 登录用户最高一笔所在位次；若本地无该用户的出价，显示"未上榜"。
 *
 * 排名计算策略：
 * - 维护 `Map<userId, BidEntry>`，每次新 BID 覆盖同 userId 的旧条目。
 * - 排序时按 `price desc, ts asc`（同价先到者优先，符合拍卖直觉）。
 * - 当前用户最高价 = `myEntry?.price`；我的排名 = 在排序后数组中的下标 + 1。
 */
export interface BidEntry {
  userId: number;
  /** 出价金额（字符串） */
  price: string;
  /** 该用户最近一次出价时间（毫秒） */
  ts: number;
}

export interface RankingPanelProps {
  /** 已经按"金额 desc, 时间 asc"排好的前 N 条 */
  top: BidEntry[];
  /** 完整表（用于查"我的排名"） */
  all: BidEntry[];
  /** 当前登录用户 id；未传则不显示"我的排名" */
  currentUserId?: number | null;
  /** Top-N 截断大小，默认 10 */
  topN?: number;
  /** 最多展示多少个用户名/数字；超出折叠 */
  maxRows?: number;
}

export function RankingPanel({
  top,
  all,
  currentUserId,
  topN: _topN = 10,
  maxRows = 10,
}: RankingPanelProps) {
  const myEntry =
    currentUserId != null ? all.find((b) => b.userId === currentUserId) : null;
  const myRank = myEntry
    ? all.findIndex((b) => b.userId === currentUserId) + 1
    : null;

  return (
    <div
      className="ranking-panel"
      style={{
        padding: 16,
        borderTop: '1px solid #eee',
        background: '#fafafa',
      }}
    >
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'baseline',
          marginBottom: 8,
        }}
      >
        <h3 style={{ margin: 0, fontSize: 16 }}>实时榜单</h3>
        {currentUserId != null && (
          <div style={{ fontSize: 13, color: '#666' }}>
            我的排名：
            {myRank == null ? (
              <span style={{ color: '#999' }}>未上榜</span>
            ) : (
              <span style={{ color: '#c0392b', fontWeight: 600 }}>
                {' '}
                #{myRank}
              </span>
            )}
            {myEntry && (
              <span style={{ marginLeft: 8 }}>¥{myEntry.price}</span>
            )}
          </div>
        )}
      </div>
      {top.length === 0 ? (
        <div style={{ color: '#999', fontSize: 14, padding: '8px 0' }}>
          暂无出价
        </div>
      ) : (
        <ol
          style={{
            margin: 0,
            padding: 0,
            listStyle: 'none',
            maxHeight: maxRows * 32,
            overflow: 'auto',
          }}
        >
          {top.slice(0, maxRows).map((b, i) => {
            const isMe = currentUserId != null && b.userId === currentUserId;
            return (
              <li
                key={b.userId}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  padding: '6px 0',
                  borderBottom: '1px solid #f0f0f0',
                  fontWeight: isMe ? 600 : 400,
                  color: isMe ? '#c0392b' : 'inherit',
                }}
              >
                <span>
                  <span
                    style={{
                      display: 'inline-block',
                      width: 24,
                      color: i < 3 ? '#c0392b' : '#666',
                    }}
                  >
                    #{i + 1}
                  </span>
                  用户 {b.userId}
                </span>
                <span style={{ fontVariantNumeric: 'tabular-nums' }}>
                  ¥{b.price}
                </span>
              </li>
            );
          })}
        </ol>
      )}
    </div>
  );
}

export default RankingPanel;
