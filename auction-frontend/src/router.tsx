import { createBrowserRouter, Navigate } from 'react-router-dom';
import App from './App';
import { LiveRoomPage } from './pages/h5/LiveRoomPage';
import { PaymentPage } from './pages/h5/PaymentPage';
import { MyOrdersPage } from './pages/h5/MyOrdersPage';

// H5 home: 简化的入口（v1 阶段只是一个占位跳转；后续 Task 4.x 接入拍卖列表）
const H5Home = () => (
  <div style={{ padding: 16 }}>
    <h2>直播间</h2>
    <p style={{ color: '#666' }}>从 URL 进入 <code>/auction/:id</code> 即可访问直播间。</p>
    <p style={{ marginTop: 16 }}>
      <a href="/my-orders">查看我的订单</a>
    </p>
  </div>
);

// Admin pages (skeleton placeholders — real pages land in Tasks 4.7/4.8)
const AdminDashboard = () => <div style={{ padding: 16 }}><h2>管理后台</h2><p>即将上线：仪表盘</p></div>;
const AdminAuctions = () => <div style={{ padding: 16 }}><h2>拍卖管理</h2><p>即将上线：拍卖列表</p></div>;
const AdminAuctionNew = () => <div style={{ padding: 16 }}><h2>新建拍卖</h2><p>即将上线：创建表单</p></div>;

export const router = createBrowserRouter([
  {
    path: '/',
    element: <App />,
    children: [
      // H5 routes
      { index: true, element: <H5Home /> },
      { path: 'auction/:id', element: <LiveRoomPage /> },
      { path: 'pay/:orderId', element: <PaymentPage /> },
      { path: 'my-orders', element: <MyOrdersPage /> },

      // Admin routes
      { path: 'admin', element: <AdminDashboard /> },
      { path: 'admin/auctions', element: <AdminAuctions /> },
      { path: 'admin/auctions/new', element: <AdminAuctionNew /> },

      // Fallback
      { path: '*', element: <Navigate to="/" replace /> }
    ]
  }
]);
