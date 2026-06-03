import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import dayjs from 'dayjs';
import {
  Button,
  Card,
  DotLoading,
  Empty,
  ErrorBlock,
  Space,
  Tag,
} from 'antd-mobile';

/**
 * OrderManagePage — 订单管理（Task 4.8，v1 简化）
 *
 * 数据：`GET /api/user/{userId}/orders`
 *
 * 实现说明（v1 简化）：
 * - 当前没有专门的 `/api/admin/orders` 接口，这里复用了用户级订单接口作为过渡。
 *   后续 Phase 5 接入归档/数据后台时，应替换为管理员视角的列表。
 * - 列表用 Card+CSS grid 自建"表格"，与 AuctionManagePage 保持视觉一致。
 */

interface OrderItem {
  id: number;
  auctionId: number;
  buyerId: number;
  finalPrice: string;
  status: string;
  paidAmount: string | null;
  transactionId: string | null;
  paidAt: string | null;
}

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

const STATUS_TAG_COLOR: Record<string, string> = {
  PENDING: 'warning',
  PAID: 'primary',
  CLOSED: 'success',
  CANCELLED: 'default',
};

const STATUS_LABEL: Record<string, string> = {
  PENDING: '待支付',
  PAID: '已支付',
  CLOSED: '已完成',
  CANCELLED: '已取消',
};

const tableCellStyle: React.CSSProperties = {
  padding: '10px 12px',
  borderBottom: '1px solid #f0f0f0',
  fontSize: 13,
  color: '#333',
  verticalAlign: 'middle',
};

const tableHeaderStyle: React.CSSProperties = {
  ...tableCellStyle,
  fontWeight: 600,
  backgroundColor: '#fafafa',
  color: '#666',
  fontSize: 12,
};

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const t = Date.parse(iso);
  if (!Number.isFinite(t)) return iso;
  return dayjs(t).format('YYYY-MM-DD HH:mm');
}

export function OrderManagePage() {
  const navigate = useNavigate();
  const [orders, setOrders] = useState<OrderItem[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [currentUserId, setCurrentUserId] = useState<number | null>(null);

  useEffect(() => {
    try {
      const raw = localStorage.getItem('current_user_id');
      if (raw && /^\d+$/.test(raw)) setCurrentUserId(Number(raw));
    } catch {
      // ignore
    }
  }, []);

  const load = useCallback(async () => {
    if (currentUserId == null) return;
    try {
      const r = await axios.get<ApiEnvelope<OrderItem[]>>(
        `/api/user/${currentUserId}/orders`,
      );
      setOrders(r.data.data ?? []);
    } catch (err: unknown) {
      setLoadError((err as Error)?.message ?? '加载订单失败');
    }
  }, [currentUserId]);

  useEffect(() => {
    void load();
  }, [load]);

  if (currentUserId == null) {
    return (
      <div>
        <h2 style={{ margin: '0 0 16px', fontSize: 20 }}>订单管理</h2>
        <ErrorBlock
          status="default"
          title="未设置 current_user_id"
          description="请先在浏览器 localStorage 中设置 current_user_id（数字）后刷新页面。"
        />
      </div>
    );
  }

  if (loadError) {
    return (
      <ErrorBlock
        status="default"
        title="加载订单失败"
        description={loadError}
      />
    );
  }

  if (orders == null) {
    return (
      <div
        style={{
          padding: 24,
          display: 'flex',
          alignItems: 'center',
          gap: 8,
        }}
      >
        <DotLoading /> <span>加载中…</span>
      </div>
    );
  }

  return (
    <div>
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          marginBottom: 16,
          gap: 12,
        }}
      >
        <h2 style={{ margin: 0, fontSize: 20 }}>订单管理</h2>
        <Space>
          <Button size="small" fill="none" onClick={() => void load()}>
            刷新
          </Button>
        </Space>
      </div>

      <Card style={{ borderRadius: 8 }}>
        <div
          style={{
            marginBottom: 8,
            fontSize: 12,
            color: '#999',
          }}
        >
          v1 简化：当前为当前用户 {currentUserId} 的订单列表；后续接入管理员视角全量订单。
        </div>

        {orders.length === 0 ? (
          <Empty
            description="暂无订单"
            style={{ padding: '32px 0' }}
          />
        ) : (
          <div style={{ overflowX: 'auto' }}>
            <table
              style={{
                width: '100%',
                minWidth: 720,
                borderCollapse: 'collapse',
              }}
            >
              <thead>
                <tr>
                  <th style={tableHeaderStyle}>订单 ID</th>
                  <th style={tableHeaderStyle}>拍卖 ID</th>
                  <th style={tableHeaderStyle}>买家</th>
                  <th style={tableHeaderStyle}>成交价</th>
                  <th style={tableHeaderStyle}>实付</th>
                  <th style={tableHeaderStyle}>状态</th>
                  <th style={tableHeaderStyle}>交易号</th>
                  <th style={tableHeaderStyle}>支付时间</th>
                  <th style={tableHeaderStyle}>操作</th>
                </tr>
              </thead>
              <tbody>
                {orders.map((o) => {
                  const tagColor = STATUS_TAG_COLOR[o.status] ?? 'default';
                  const label = STATUS_LABEL[o.status] ?? o.status;
                  return (
                    <tr key={o.id}>
                      <td style={tableCellStyle}>#{o.id}</td>
                      <td style={tableCellStyle}>#{o.auctionId}</td>
                      <td style={tableCellStyle}>{o.buyerId}</td>
                      <td
                        style={{
                          ...tableCellStyle,
                          color: '#c0392b',
                          fontWeight: 600,
                          fontVariantNumeric: 'tabular-nums',
                        }}
                      >
                        ¥{o.finalPrice}
                      </td>
                      <td
                        style={{
                          ...tableCellStyle,
                          fontVariantNumeric: 'tabular-nums',
                        }}
                      >
                        {o.paidAmount ? `¥${o.paidAmount}` : '—'}
                      </td>
                      <td style={tableCellStyle}>
                        <Tag color={tagColor} fill="outline">
                          {label}
                        </Tag>
                      </td>
                      <td
                        style={{
                          ...tableCellStyle,
                          fontFamily: 'monospace',
                          fontSize: 12,
                        }}
                      >
                        {o.transactionId ?? '—'}
                      </td>
                      <td style={tableCellStyle}>{formatTime(o.paidAt)}</td>
                      <td style={tableCellStyle}>
                        {o.status === 'PENDING' ? (
                          <Button
                            size="mini"
                            color="primary"
                            fill="outline"
                            onClick={() => navigate(`/pay/${o.id}`)}
                          >
                            去支付
                          </Button>
                        ) : (
                          <span style={{ color: '#bbb' }}>—</span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}

export default OrderManagePage;
