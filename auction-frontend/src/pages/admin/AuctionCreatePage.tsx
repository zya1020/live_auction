import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import axios from 'axios';
import dayjs from 'dayjs';
import {
  Button,
  Card,
  DatePicker,
  Form,
  Input,
  Space,
  Stepper,
  Switch,
  Toast,
} from 'antd-mobile';

/**
 * AuctionCreatePage — 新建拍卖表单（Task 4.7）
 *
 * 字段映射（与计划 §Task 4.7 一致）：
 *  - title          → 商品标题
 *  - liveStreamUrl  → 直播源 URL
 *  - startPrice     → 起拍价
 *  - increment      → 加价幅度
 *  - maxPrice       → 封顶价（可选）
 *  - autoExtend     → 自动延时（默认开）
 *  - durationSeconds→ 时长（秒），默认 300，范围 60~86400
 *  - startTime      → 开始时间（DatePicker，precision=minute）
 *
 * 提交：
 *  POST /api/admin/auction
 *  头：X-User-Id: <currentUserId>（从 localStorage 取，与 H5 页保持一致）
 *  body：包含上述字段（与后端 DTO `CreateAuctionRequest` 兼容；
 *        若后端 DTO 不接受 liveStreamUrl，Jackson 会忽略该字段）。
 *
 * 设计取舍：
 *  - 全部用 antd-mobile 的 `Form` + `Form.Item` 组件；数值字段用 `Stepper` 替代
 *    `InputNumber`（antd-mobile v5 没有 InputNumber），Stepper 自带 min/max 约束。
 *  - DatePicker 用 `precision="minute"` 代替计划里的 `showTime`，符合 mobile
 *    picker 交互；onConfirm 时把 Date 序列化为 ISO 字符串发送。
 *  - 服务端 `CreateAuctionRequest` 是 LocalDateTime（UTC），发送 ISO 格式
 *    `YYYY-MM-DDTHH:mm:ss` 即可被 Jackson 反序列化。
 */

interface CreateAuctionFormValues {
  title: string;
  liveStreamUrl?: string;
  startPrice: number;
  increment: number;
  maxPrice?: number;
  autoExtend: boolean;
  durationSeconds: number;
  startTime: Date;
}

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

// 与后端 CreateAuctionRequest 校验规则对齐
const DURATION_MIN = 60;
const DURATION_MAX = 86400;
const INCREMENT_MIN = 0.01;
const INCREMENT_MAX = 10000;

export function AuctionCreatePage() {
  const navigate = useNavigate();
  const [submitting, setSubmitting] = useState(false);
  const [currentUserId, setCurrentUserId] = useState<number | null>(null);

  const [form] = Form.useForm<CreateAuctionFormValues>();

  useEffect(() => {
    try {
      const raw = localStorage.getItem('current_user_id');
      if (raw && /^\d+$/.test(raw)) setCurrentUserId(Number(raw));
    } catch {
      // ignore
    }
  }, []);

  const handleFinish = async (values: CreateAuctionFormValues) => {
    if (currentUserId == null) {
      Toast.show({
        icon: 'fail',
        content: '未设置 current_user_id，无法提交',
      });
      return;
    }

    setSubmitting(true);
    try {
      // Date → ISO LocalDateTime 字符串（与后端 Jackson 默认格式一致）
      const startTimeIso = dayjs(values.startTime).format(
        'YYYY-MM-DDTHH:mm:ss',
      );
      const payload = {
        title: values.title,
        liveStreamUrl: values.liveStreamUrl ?? null,
        startPrice: values.startPrice,
        increment: values.increment,
        maxPrice: values.maxPrice ?? null,
        autoExtend: values.autoExtend,
        durationSeconds: values.durationSeconds,
        startTime: startTimeIso,
      };
      await axios.post<ApiEnvelope<unknown>>('/api/admin/auction', payload, {
        headers: { 'X-User-Id': String(currentUserId) },
      });
      Toast.show({ icon: 'success', content: '发布成功' });
      navigate('/admin/auctions');
    } catch (err: unknown) {
      const msg =
        (err as { response?: { data?: { message?: string } } })?.response?.data
          ?.message ??
        (err as Error)?.message ??
        '发布失败';
      Toast.show({ icon: 'fail', content: `发布失败：${msg}` });
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div>
      <h2 style={{ margin: '0 0 16px', fontSize: 20 }}>新建拍卖</h2>

      <Card style={{ borderRadius: 8, maxWidth: 720 }}>
        <Form
          form={form}
          layout="vertical"
          initialValues={{
            title: '',
            liveStreamUrl: '',
            startPrice: 0,
            increment: 1,
            maxPrice: undefined,
            autoExtend: true,
            durationSeconds: 300,
          }}
          onFinish={handleFinish}
          footer={
            <Space direction="vertical" block>
              <Button
                block
                type="submit"
                color="primary"
                loading={submitting}
                disabled={currentUserId == null}
              >
                {currentUserId == null ? '未设置 current_user_id' : '发布'}
              </Button>
              <Button
                block
                fill="none"
                onClick={() => form.resetFields()}
                disabled={submitting}
              >
                重置
              </Button>
            </Space>
          }
        >
          <Form.Item
            name="title"
            label="商品标题"
            rules={[{ required: true, message: '请输入商品标题' }]}
          >
            <Input placeholder="如：限量版球鞋" clearable />
          </Form.Item>

          <Form.Item name="liveStreamUrl" label="直播源 URL">
            <Input placeholder="/livestream/demo.mp4" clearable />
          </Form.Item>

          <Form.Item
            name="startPrice"
            label="起拍价"
            rules={[{ required: true, message: '请输入起拍价' }]}
            childElementPosition="right"
          >
            <Stepper min={0} digits={2} />
          </Form.Item>

          <Form.Item
            name="increment"
            label="加价幅度"
            rules={[
              { required: true, message: '请输入加价幅度' },
              {
                validator: (_, value: number) => {
                  if (value == null) return Promise.resolve();
                  if (value < INCREMENT_MIN || value > INCREMENT_MAX) {
                    return Promise.reject(
                      new Error(
                        `加价幅度应在 ${INCREMENT_MIN}~${INCREMENT_MAX} 之间`,
                      ),
                    );
                  }
                  return Promise.resolve();
                },
              },
            ]}
            childElementPosition="right"
          >
            <Stepper min={INCREMENT_MIN} max={INCREMENT_MAX} digits={2} />
          </Form.Item>

          <Form.Item
            name="maxPrice"
            label="封顶价（可选）"
            childElementPosition="right"
          >
            <Stepper min={0} digits={2} />
          </Form.Item>

          <Form.Item
            name="durationSeconds"
            label="时长（秒）"
            rules={[
              { required: true, message: '请输入时长' },
              {
                validator: (_, value: number) => {
                  if (value == null) return Promise.resolve();
                  if (value < DURATION_MIN || value > DURATION_MAX) {
                    return Promise.reject(
                      new Error(
                        `时长应在 ${DURATION_MIN}~${DURATION_MAX} 秒之间`,
                      ),
                    );
                  }
                  return Promise.resolve();
                },
              },
            ]}
            childElementPosition="right"
          >
            <Stepper
              min={DURATION_MIN}
              max={DURATION_MAX}
              step={60}
              digits={0}
            />
          </Form.Item>

          <Form.Item
            name="startTime"
            label="开始时间"
            rules={[{ required: true, message: '请选择开始时间' }]}
            childElementPosition="right"
            trigger="onConfirm"
          >
            <DatePicker precision="minute">
              {(value) => (
                <Button
                  fill="none"
                  style={{
                    textAlign: 'left',
                    color: value ? '#333' : '#999',
                  }}
                >
                  {value
                    ? dayjs(value).format('YYYY-MM-DD HH:mm')
                    : '点击选择开始时间'}
                </Button>
              )}
            </DatePicker>
          </Form.Item>

          <Form.Item
            name="autoExtend"
            label="自动延时"
            valuePropName="checked"
            childElementPosition="right"
          >
            <Switch />
          </Form.Item>
        </Form>
      </Card>
    </div>
  );
}

export default AuctionCreatePage;
