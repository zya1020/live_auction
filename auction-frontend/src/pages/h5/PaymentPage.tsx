import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import axios from 'axios';
import { Button, Card, DotLoading, ErrorBlock, Space, Tag, Toast } from 'antd-mobile';

/**
 * PaymentPage — 订单支付页（Task 4.6）
 *
 * 流程：
 * 1. 从 URL `:orderId` 拿订单 id，挂载时拉取订单详情（GET /api/order/{id}）。
 * 2. 用户点击"确认支付（模拟）" → POST /api/order/{id}/pay
 * 3. 成功 → Toast 提示，跳转 `/my-orders`；失败 → Toast 错误。
 *
 * 设计取舍：
 * - 用 `currentUserId` 通过 `X-User-Id` 头显式传给后端。
 *   后续接入 JWT 后换成 Authorization Bearer 头即可。
 * - 拉取与支付都包在 loading / error state 里，避免按钮双击。
 */

interface OrderDetail {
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
  PAID: 'success',
  CLOSED: 'default',
  CANCELLED: 'default',
};

export function PaymentPage() {
  const { orderId } = useParams<{ orderId: string }>();
  const navigate = useNavigate();
  const [order, setOrder] = useState<OrderDetail | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [paying, setPaying] = useState(false);
  const [paid, setPaid] = useState(false);

  // 当前用户 id — 与 LiveRoomPage 同样从 localStorage 取；后续替换为 auth store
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
    if (!orderId) return;
    let mounted = true;
    axios
      .get<ApiEnvelope<OrderDetail>>(`/api/order/${orderId}`)
      .then((r) => {
        if (!mounted) return;
        setOrder(r.data.data);
        // 如果已支付，直接展示"已支付"
        if (r.data.data.status === 'PAID' || r.data.data.status === 'CLOSED') {
          setPaid(true);
        }
      })
      .catch((err) => {
        if (!mounted) return;
        setLoadError(err?.message ?? 'load failed');
      });
    return () => {
      mounted = false;
    };
  }, [orderId]);

  const handlePay = async () => {
    if (!orderId || paying) return;
    setPaying(true);
    try {
      await axios.post<ApiEnvelope<OrderDetail>>(
        `/api/order/${orderId}/pay`,
        {},
        {
          headers: currentUserId != null ? { 'X-User-Id': String(currentUserId) } : {},
        },
      );
      Toast.show({ icon: 'success', content: '支付成功！' });
      setPaid(true);
      // 1.2s 后跳转到我的订单，让用户看到"已支付"态
      window.setTimeout(() => navigate('/my-orders'), 1200);
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message
        ?? (err as Error)?.message
        ?? '支付失败';
      Toast.show({ icon: 'fail', content: `支付失败：${msg}` });
    } finally {
      setPaying(false);
    }
  };

  if (loadError) {
    return (
      <div style={{ padding: 16 }}>
        <ErrorBlock status="default" title="加载订单失败" description={loadError} />
      </div>
    );
  }
  if (!order) {
    return (
      <div style={{ padding: 24, display: 'flex', alignItems: 'center', gap: 8 }}>
        <DotLoading /> <span>加载订单中…</span>
      </div>
    );
  }

  if (paid) {
    return (
      <div style={{ padding: 16 }}>
        <Card>
          <div
            style={{
              padding: '24px 0',
              textAlign: 'center',
            }}
          >
            <div
              style={{
                fontSize: 56,
                lineHeight: 1,
                marginBottom: 12,
              }}
              aria-hidden
            >
              ✅
            </div>
            <div style={{ fontSize: 20, fontWeight: 700, color: '#2c3e50' }}>
              支付成功
            </div>
            <div style={{ marginTop: 8, color: '#666' }}>
              订单 #{order.id} 已完成支付
            </div>
          </div>
          <Button
            block
            color="primary"
            style={{ marginTop: 8 }}
            onClick={() => navigate('/my-orders')}
          >
            查看我的订单
          </Button>
          <Button
            block
            fill="none"
            style={{ marginTop: 8 }}
            onClick={() => navigate('/')}
          >
            返回首页
          </Button>
        </Card>
      </div>
    );
  }

  const statusColor = STATUS_TAG_COLOR[order.status] ?? 'default';

  return (
    <div style={{ padding: 16 }}>
      <Card title={`订单 #${order.id}`}>
        <Space direction="vertical" block>
          <div style={{ display: 'flex', justifyContent: 'space-between' }}>
            <span style={{ color: '#666' }}>拍卖 ID</span>
            <span>#{order.auctionId}</span>
          </div>
          <div style={{ display: 'flex', justifyContent: 'space-between' }}>
            <span style={{ color: '#666' }}>买家</span>
            <span>用户 {order.buyerId}</span>
          </div>
          <div
            style={{
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
            }}
          >
            <span style={{ color: '#666' }}>状态</span>
            <Tag color={statusColor}>{order.status}</Tag>
          </div>
          <div
            style={{
              display: 'flex',
              justifyContent: 'space-between',
              paddingTop: 8,
              borderTop: '1px solid #eee',
              fontSize: 18,
              fontWeight: 700,
            }}
          >
            <span>应付金额</span>
            <span style={{ color: '#c0392b' }}>¥{order.finalPrice}</span>
          </div>
        </Space>
      </Card>

      <div style={{ marginTop: 16 }}>
        <Button
          block
          color="danger"
          loading={paying}
          disabled={order.status !== 'PENDING'}
          onClick={handlePay}
        >
          {order.status === 'PENDING' ? '确认支付（模拟）' : '该订单不可支付'}
        </Button>
        <Button
          block
          fill="none"
          style={{ marginTop: 8 }}
          onClick={() => navigate('/my-orders')}
        >
          返回我的订单
        </Button>
      </div>
    </div>
  );
}

export default PaymentPage;
