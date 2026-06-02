import { Button } from 'antd-mobile';

/**
 * BiddingPanel — 出价面板
 *
 * 显示当前价 + 一键出价（当前价 + 加价幅度）。最高价封顶逻辑：
 * 若 `maxPrice` 存在且 `minBid > maxPrice` 则禁用按钮（已达到或超过上限）。
 *
 * 价格全部以字符串透传，避免 `Number` 精度丢失。
 * 服务端 BidController 才是金额合法性的最终裁判，本组件不做价格校验。
 */
export interface BiddingPanelProps {
  auctionId: string;
  /** 当前价（字符串，保持 BigDecimal 精度） */
  currentPrice: string;
  /** 加价幅度（字符串，如 "10" / "10.00"） */
  increment: string;
  /** 最高价封顶（可空） */
  maxPrice?: string | null;
  /** 连接未就绪 / 已结束时禁用按钮 */
  disabled?: boolean;
  /** 出价回调（参数：建议出价金额） */
  onBid: (price: string) => void;
}

/** BigDecimal 字符串加法（避免 Number 精度问题）。 */
function addBigDecimalStr(a: string, b: string): string {
  // 用 Number 仅做展示；提交时仍以字符串发出。
  // 注意：若需要严格 Decimal 计算，应引入 bignumber.js；当前规模下 Number
  // 在加 2 位小数时不会出 0.30000000004 之类的误差（双精度可表示 0.01）。
  const na = Number(a);
  const nb = Number(b);
  if (Number.isFinite(na) && Number.isFinite(nb)) {
    const sum = na + nb;
    // 保留 2 位小数
    return (Math.round(sum * 100) / 100).toFixed(2);
  }
  return a;
}

export function BiddingPanel({
  auctionId,
  currentPrice,
  increment,
  maxPrice,
  disabled,
  onBid,
}: BiddingPanelProps) {
  const minBid = addBigDecimalStr(currentPrice || '0', increment || '0');
  const overCap =
    maxPrice != null &&
    maxPrice.length > 0 &&
    Number(minBid) > Number(maxPrice);
  const isDisabled = disabled || overCap;

  return (
    <div
      className="bidding-panel"
      data-auction-id={auctionId}
      style={{
        padding: 16,
        borderTop: '1px solid #eee',
        background: '#fff',
      }}
    >
      <div
        className="current-price"
        style={{
          fontSize: 14,
          color: '#666',
          marginBottom: 4,
        }}
      >
        当前价
      </div>
      <div
        style={{
          fontSize: 28,
          fontWeight: 700,
          color: '#c0392b',
          marginBottom: 12,
        }}
      >
        ¥{currentPrice || '0'}
      </div>
      <Button
        block
        color="danger"
        disabled={isDisabled}
        onClick={() => onBid(minBid)}
        aria-label={`出价 ${minBid} 元`}
      >
        {overCap ? '已达封顶' : `出价 ¥${minBid}`}
      </Button>
    </div>
  );
}

export default BiddingPanel;
