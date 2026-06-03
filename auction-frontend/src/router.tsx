import { createBrowserRouter, Navigate } from 'react-router-dom';
import App from './App';
import { LiveRoomPage } from './pages/h5/LiveRoomPage';
import { PaymentPage } from './pages/h5/PaymentPage';
import { MyOrdersPage } from './pages/h5/MyOrdersPage';
import { AdminLayout } from './pages/admin/AdminLayout';
import { DashboardPage } from './pages/admin/DashboardPage';
import { AuctionCreatePage } from './pages/admin/AuctionCreatePage';
import { AuctionManagePage } from './pages/admin/AuctionManagePage';
import { OrderManagePage } from './pages/admin/OrderManagePage';

// H5 home: 简化的入口（v1 阶段只是一个占位跳转；后续 Task 4.x 接入拍卖列表）
const H5Home = () => (
  <div style={{ padding: 16 }}>
    <h2>直播间</h2>
    <p style={{ color: '#666' }}>从 URL 进入 <code>/auction/:id</code> 即可访问直播间。</p>
    <p style={{ marginTop: 16 }}>
      <a href="/my-orders">查看我的订单</a>
    </p>
    <p style={{ marginTop: 16 }}>
      <a href="/admin">进入管理后台</a>
    </p>
  </div>
);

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

      // Admin routes (Task 4.7/4.8) — nested under AdminLayout
      {
        path: 'admin',
        element: <AdminLayout />,
        children: [
          { index: true, element: <DashboardPage /> },
          { path: 'auctions', element: <AuctionManagePage /> },
          { path: 'auctions/new', element: <AuctionCreatePage /> },
          { path: 'orders', element: <OrderManagePage /> },
        ],
      },

      // Fallback
      { path: '*', element: <Navigate to="/" replace /> }
    ]
  }
]);
