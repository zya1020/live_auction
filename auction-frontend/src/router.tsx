import { createBrowserRouter, Navigate } from 'react-router-dom';
import App from './App';

// H5 pages (skeleton placeholders — real pages land in Tasks 4.3+)
const H5Home = () => <div style={{ padding: 16 }}><h2>H5 首页</h2><p>即将上线：拍卖列表</p></div>;
const H5AuctionRoom = () => <div style={{ padding: 16 }}><h2>直播间</h2><p>即将上线：实时出价 (Task 4.3+)</p></div>;
const H5Pay = () => <div style={{ padding: 16 }}><h2>支付</h2><p>即将上线：订单支付</p></div>;
const H5MyOrders = () => <div style={{ padding: 16 }}><h2>我的订单</h2><p>即将上线：订单列表</p></div>;

// Admin pages (skeleton placeholders — real pages land in Tasks 4.6+)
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
      { path: 'auction/:id', element: <H5AuctionRoom /> },
      { path: 'pay/:orderId', element: <H5Pay /> },
      { path: 'my-orders', element: <H5MyOrders /> },

      // Admin routes
      { path: 'admin', element: <AdminDashboard /> },
      { path: 'admin/auctions', element: <AdminAuctions /> },
      { path: 'admin/auctions/new', element: <AdminAuctionNew /> },

      // Fallback
      { path: '*', element: <Navigate to="/" replace /> }
    ]
  }
]);
