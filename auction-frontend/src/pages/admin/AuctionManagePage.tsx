import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import dayjs from 'dayjs';
import {
  Button,
  Card,
  Dialog,
  DotLoading,
  Empty,
  ErrorBlock,
  Input,
  Space,
  Tag,
  Toast,
} from 'antd-mobile';
// Dialog.show 返回的 handler 类型；从 antd-mobile 顶层未导出，使用 ReturnType 推断
type DialogHandler = ReturnType<typeof Dialog.show>;

/**
 * AuctionManagePage — 拍卖管理 + 取消（Task 4.8）
 *
 * 数据：`GET /api/auction?page=0&size=200` 拉全量
 * 取消：`POST /api/admin/auction/{id}/cancel`，body `{ reason }`
 *
 * 实现说明（v1）：
 * - antd-mobile v5 没有 `Table`，用 Card+CSS grid 自建一个简洁的"表格"。
 * - 取消确认用 antd-mobile 的 `Dialog.show({...})`，比 `window.prompt` 在 mobile
 *   体验好；同时支持 desktop 的 modal 形态。
 * - 取消按钮仅对 PENDING / ACTIVE 状态显示（其他状态后端会拒绝）。
 */

interface AuctionRule {
  startPrice: string;
  increment: string;
  maxPrice: string | null;
}

interface AuctionItem {
  id: number;
  sellerId: number;
  title: string;
  coverUrl: string | null;
  description: string | null;
  liveStreamUrl: string | null;
  status: string;
  startTime: string;
  endTime: string;
  relistCount: number;
  startPrice?: string;
  increment?: string;
  maxPrice?: string | null;
  autoExtend?: boolean | null;
  extendSeconds?: number | null;
  rule: AuctionRule;
}

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

const STATUS_TAG_COLOR: Record<string, string> = {
  PENDING: 'warning',
  ACTIVE: 'primary',
  ENDED: 'success',
  UNSOLD: 'default',
  CANCELLED: 'default',
};

const STATUS_LABEL: Record<string, string> = {
  PENDING: '待开始',
  ACTIVE: '拍卖中',
  ENDED: '已结束',
  UNSOLD: '流拍',
  CANCELLED: '已取消',
};

const CANCELABLE_STATUSES = new Set(['PENDING', 'ACTIVE']);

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

const currentPriceOf = (a: AuctionItem): string =>
  a.startPrice ?? a.rule?.startPrice ?? '0';

export function AuctionManagePage() {
  const navigate = useNavigate();
  const [auctions, setAuctions] = useState<AuctionItem[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [cancellingId, setCancellingId] = useState<number | null>(null);
  const [keyword, setKeyword] = useState('');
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
    try {
      const r = await axios.get<ApiEnvelope<AuctionItem[]>>('/api/auction', {
        params: { page: 0, size: 200 },
      });
      setAuctions(r.data.data ?? []);
    } catch (err: unknown) {
      setLoadError(
        (err as Error)?.message ?? '加载拍卖列表失败',
      );
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleCancel = (id: number) => {
    if (currentUserId == null) {
      Toast.show({
        icon: 'fail',
        content: '未设置 current_user_id，无法取消',
      });
      return;
    }
    let reason = '';
    let handler: DialogHandler | null = null;
    handler = Dialog.show({
      title: '取消拍卖',
      content: (
        <div style={{ paddingTop: 8 }}>
          <div
            style={{ fontSize: 13, color: '#666', marginBottom: 8 }}
          >
            请填写取消原因（必填）
          </div>
          <Input
            placeholder="如：商品问题、临时下架"
            onChange={(v) => {
              reason = v;
            }}
          />
        </div>
      ),
      closeOnAction: false,
      actions: [
        {
          key: 'cancel',
          text: '再想想',
          onClick: () => {
            handler?.close();
          },
        },
        {
          key: 'confirm',
          text: '确认取消',
          bold: true,
          danger: true,
          onClick: async () => {
            if (!reason || !reason.trim()) {
              Toast.show({ icon: 'fail', content: '请输入取消原因' });
              return;
            }
            try {
              setCancellingId(id);
              await axios.post(
                `/api/admin/auction/${id}/cancel`,
                { reason: reason.trim() },
                {
                  headers: { 'X-User-Id': String(currentUserId) },
                },
              );
              Toast.show({ icon: 'success', content: '已取消' });
              handler?.close();
              await load();
            } catch (err: unknown) {
              const msg =
                (err as { response?: { data?: { message?: string } } })
                  ?.response?.data?.message ??
                (err as Error)?.message ??
                '取消失败';
              Toast.show({ icon: 'fail', content: `取消失败：${msg}` });
            } finally {
              setCancellingId(null);
            }
          },
        },
      ],
    });
  };

  if (loadError) {
    return (
      <ErrorBlock
        status="default"
        title="加载拍卖列表失败"
        description={loadError}
      />
    );
  }

  if (auctions == null) {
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

  const filtered = keyword
    ? auctions.filter((a) =>
        a.title.toLowerCase().includes(keyword.toLowerCase()),
      )
    : auctions;

  return (
    <div>
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          marginBottom: 16,
          gap: 12,
          flexWrap: 'wrap',
        }}
      >
        <h2 style={{ margin: 0, fontSize: 20 }}>拍卖管理</h2>
        <Space>
          <Button
            size="small"
            fill="none"
            onClick={() => void load()}
            disabled={cancellingId != null}
          >
            刷新
          </Button>
          <Button
            size="small"
            color="primary"
            onClick={() => navigate('/admin/auctions/new')}
          >
            新建拍卖
          </Button>
        </Space>
      </div>

      <Card style={{ borderRadius: 8 }}>
        <div style={{ marginBottom: 12 }}>
          <Input
            placeholder="按标题筛选"
            value={keyword}
            onChange={(v) => setKeyword(v)}
            clearable
          />
        </div>

        {filtered.length === 0 ? (
          <Empty
            description={keyword ? '没有匹配的拍卖' : '暂无拍卖'}
            style={{ padding: '32px 0' }}
          />
        ) : (
          <div
            style={{
              overflowX: 'auto',
            }}
          >
            <table
              style={{
                width: '100%',
                minWidth: 720,
                borderCollapse: 'collapse',
              }}
            >
              <thead>
                <tr>
                  <th style={tableHeaderStyle}>ID</th>
                  <th style={tableHeaderStyle}>标题</th>
                  <th style={tableHeaderStyle}>状态</th>
                  <th style={tableHeaderStyle}>当前价</th>
                  <th style={tableHeaderStyle}>开始时间</th>
                  <th style={tableHeaderStyle}>结束时间</th>
                  <th style={tableHeaderStyle}>重拍</th>
                  <th style={tableHeaderStyle}>操作</th>
                </tr>
              </thead>
              <tbody>
                {filtered.map((a) => {
                  const tagColor = STATUS_TAG_COLOR[a.status] ?? 'default';
                  const label = STATUS_LABEL[a.status] ?? a.status;
                  const cancelable = CANCELABLE_STATUSES.has(a.status);
                  return (
                    <tr key={a.id}>
                      <td style={tableCellStyle}>#{a.id}</td>
                      <td
                        style={{
                          ...tableCellStyle,
                          maxWidth: 240,
                          whiteSpace: 'nowrap',
                          overflow: 'hidden',
                          textOverflow: 'ellipsis',
                        }}
                        title={a.title}
                      >
                        {a.title}
                      </td>
                      <td style={tableCellStyle}>
                        <Tag color={tagColor} fill="outline">
                          {label}
                        </Tag>
                      </td>
                      <td
                        style={{
                          ...tableCellStyle,
                          color: '#c0392b',
                          fontWeight: 600,
                          fontVariantNumeric: 'tabular-nums',
                        }}
                      >
                        ¥{currentPriceOf(a)}
                      </td>
                      <td style={tableCellStyle}>
                        {formatTime(a.startTime)}
                      </td>
                      <td style={tableCellStyle}>
                        {formatTime(a.endTime)}
                      </td>
                      <td style={tableCellStyle}>{a.relistCount ?? 0}</td>
                      <td style={tableCellStyle}>
                        {cancelable ? (
                          <Button
                            size="mini"
                            color="danger"
                            fill="outline"
                            loading={cancellingId === a.id}
                            onClick={() => handleCancel(a.id)}
                          >
                            取消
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

function formatTime(iso: string | undefined | null): string {
  if (!iso) return '—';
  const t = Date.parse(iso);
  if (!Number.isFinite(t)) return iso;
  return dayjs(t).format('MM-DD HH:mm');
}

export default AuctionManagePage;
