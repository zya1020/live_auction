import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import { DotLoading, Empty, ErrorBlock, List, Tag } from 'antd-mobile';

/**
 * MyOrdersPage — 我的订单列表（Task 4.6）
 *
 * 流程：
 * 1. 挂载时 GET /api/user/{userId}/orders（后端 v1 阶段为占位，返回空列表）
 * 2. 渲染订单列表：订单号、金额、状态、跳转支付详情。
 *
 * 设计取舍：
 * - 后端 Task 3.2 之前该接口是占位空列表，UI 要优雅降级为 Empty。
 * - 状态用 antd-mobile Tag 着色，与 PaymentPage 保持视觉一致。
 * - 列表项点 → /pay/:orderId；如果已支付/关闭，按钮置灰。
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

const STATUS_COLOR: Record<string, string> = {
  PENDING: 'warning',
  PAID: 'success',
  CLOSED: 'success',
  CANCELLED: 'default',
};

const STATUS_LABEL: Record<string, string> = {
  PENDING: '待支付',
  PAID: '已支付',
  CLOSED: '已完成',
  CANCELLED: '已取消',
};

export function MyOrdersPage() {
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

  useEffect(() => {
    if (currentUserId == null) return;
    let mounted = true;
    axios
      .get<ApiEnvelope<OrderItem[]>>(`/api/user/${currentUserId}/orders`)
      .then((r) => {
        if (!mounted) return;
        setOrders(r.data.data ?? []);
      })
      .catch((err) => {
        if (!mounted) return;
        setLoadError(err?.message ?? 'load failed');
      });
    return () => {
      mounted = false;
    };
  }, [currentUserId]);

  if (loadError) {
    return (
      <div style={{ padding: 16 }}>
        <ErrorBlock status="default" title="加载订单失败" description={loadError} />
      </div>
    );
  }
  if (orders == null) {
    return (
      <div style={{ padding: 24, display: 'flex', alignItems: 'center', gap: 8 }}>
        <DotLoading /> <span>加载订单中…</span>
      </div>
    );
  }

  if (orders.length === 0) {
    return (
      <div style={{ padding: 16 }}>
        <Empty
          description="暂无订单"
          style={{ padding: '40px 0' }}
        />
      </div>
    );
  }

  return (
    <div style={{ padding: 16 }}>
      <h2 style={{ margin: '0 0 12px', fontSize: 18 }}>我的订单</h2>
      <List>
        {orders.map((o) => {
          const tagColor = STATUS_COLOR[o.status] ?? 'default';
          const label = STATUS_LABEL[o.status] ?? o.status;
          const clickable = o.status === 'PENDING';
          return (
            <List.Item
              key={o.id}
              onClick={clickable ? () => navigate(`/pay/${o.id}`) : undefined}
              description={
                <div style={{ fontSize: 12, color: '#999' }}>
                  拍卖 #{o.auctionId} · 交易号 {o.transactionId ?? '—'}
                </div>
              }
              extra={
                <Tag color={tagColor} fill="outline">
                  {label}
                </Tag>
              }
            >
              <div style={{ display: 'flex', justifyContent: 'space-between' }}>
                <span>订单 #{o.id}</span>
                <span
                  style={{
                    color: '#c0392b',
                    fontWeight: 600,
                    fontVariantNumeric: 'tabular-nums',
                  }}
                >
                  ¥{o.finalPrice}
                </span>
              </div>
            </List.Item>
          );
        })}
      </List>
    </div>
  );
}

export default MyOrdersPage;
