import { useEffect, useMemo, useState } from 'react';
import axios from 'axios';
import { Card, DotLoading, ErrorBlock } from 'antd-mobile';

/**
 * DashboardPage — 管理后台仪表盘（Task 4.7）
 *
 * 概览卡片：
 * - 今日成交：status === 'ENDED' 且 endTime 在今天内的拍卖数量
 * - 拍卖中：status === 'ACTIVE' 的数量
 * - 待开始：status === 'PENDING' 的数量
 *
 * 实现说明（v1）：
 * - 复用公开接口 `GET /api/auction`（带 page/size 拉全量），按 status 聚合。
 *   后端没有专门的 dashboard 接口；分页大时建议加 `?status=ACTIVE` 等查询参数。
 *   当前为简化版本，后续可加 `GET /api/admin/dashboard` 服务端聚合。
 * - 今日用本地 0 点为界（与后端时区一致即可；后端存 UTC，这里用本地"今天"统计
 *   不严格精确，但符合"今日"的运营直觉）。
 */

interface AuctionRule {
  startPrice: string;
  increment: string;
  maxPrice: string | null;
}

interface AuctionItem {
  id: number;
  title: string;
  status: string;
  startTime: string;
  endTime: string;
  rule: AuctionRule;
}

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

interface StatCard {
  title: string;
  value: number;
  hint: string;
  color: string;
}

function startOfTodayLocal(): number {
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function endOfTodayLocal(): number {
  const d = new Date();
  d.setHours(23, 59, 59, 999);
  return d.getTime();
}

export function DashboardPage() {
  const [auctions, setAuctions] = useState<AuctionItem[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  useEffect(() => {
    let mounted = true;
    // 拉全量（分页 0/200），v1 阶段数据量小；后续接入 dashboard 接口替换。
    axios
      .get<ApiEnvelope<AuctionItem[]>>('/api/auction', {
        params: { page: 0, size: 200 },
      })
      .then((r) => {
        if (!mounted) return;
        setAuctions(r.data.data ?? []);
      })
      .catch((err) => {
        if (!mounted) return;
        setLoadError(err?.message ?? 'load failed');
      });
    return () => {
      mounted = false;
    };
  }, []);

  const stats: StatCard[] = useMemo(() => {
    if (!auctions) {
      return [
        { title: '今日成交', value: 0, hint: '—', color: '#52c41a' },
        { title: '拍卖中', value: 0, hint: '—', color: '#1677ff' },
        { title: '待开始', value: 0, hint: '—', color: '#faad14' },
      ];
    }
    const todayStart = startOfTodayLocal();
    const todayEnd = endOfTodayLocal();

    let soldToday = 0;
    let active = 0;
    let pending = 0;
    for (const a of auctions) {
      if (a.status === 'ACTIVE') active++;
      else if (a.status === 'PENDING') pending++;
      else if (a.status === 'ENDED') {
        const end = Date.parse(a.endTime);
        if (Number.isFinite(end) && end >= todayStart && end <= todayEnd) {
          soldToday++;
        }
      }
    }
    return [
      {
        title: '今日成交',
        value: soldToday,
        hint: '今天已结束的有成交拍卖',
        color: '#52c41a',
      },
      { title: '拍卖中', value: active, hint: '正在进行的拍卖', color: '#1677ff' },
      { title: '待开始', value: pending, hint: 'PENDING 状态', color: '#faad14' },
    ];
  }, [auctions]);

  if (loadError) {
    return (
      <ErrorBlock
        status="default"
        title="加载概览失败"
        description={loadError}
      />
    );
  }

  return (
    <div>
      <h2 style={{ margin: '0 0 16px', fontSize: 20 }}>仪表盘</h2>

      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
          gap: 16,
          marginBottom: 24,
        }}
      >
        {stats.map((s) => (
          <Card
            key={s.title}
            style={{ borderRadius: 8 }}
            title={
              <div style={{ fontSize: 14, color: '#666' }}>{s.title}</div>
            }
          >
            <div
              style={{
                fontSize: 32,
                fontWeight: 700,
                color: s.color,
                lineHeight: 1.2,
                fontVariantNumeric: 'tabular-nums',
              }}
            >
              {auctions == null ? <DotLoading /> : s.value}
            </div>
            <div
              style={{
                fontSize: 12,
                color: '#999',
                marginTop: 8,
              }}
            >
              {s.hint}
            </div>
          </Card>
        ))}
      </div>

      <Card title="说明" style={{ borderRadius: 8 }}>
        <ul style={{ margin: 0, paddingLeft: 18, color: '#666', fontSize: 13 }}>
          <li>使用公开拍卖接口聚合状态；数据为客户端实时计算。</li>
          <li>后续可替换为 `GET /api/admin/dashboard` 服务端聚合。</li>
          <li>本地存储 `current_user_id` 用于提交时的 `X-User-Id` 头。</li>
        </ul>
      </Card>
    </div>
  );
}

export default DashboardPage;
