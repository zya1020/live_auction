import { NavLink, Outlet, useLocation } from 'react-router-dom';
import { useEffect, useState } from 'react';

/**
 * AdminLayout — 管理后台外壳（Task 4.7）
 *
 * 组成：
 * 1. 左侧 Sidebar：导航到 Dashboard / Auctions / Orders。
 * 2. 右侧主内容：<Outlet />，由父级 react-router 注入。
 *
 * 设计取舍：
 * - 不引入 antd-mobile SideBar，而是用纯 CSS + NavLink 实现：
 *   后台是桌面布局，固定宽 220px 侧栏更符合直觉；NavLink 自带 active 态
 *   比 antd-mobile SideBar 简单且方便配 router。
 * - 顶部 header 显示当前用户 id（从 localStorage 取，与 H5 页保持一致），
 *   方便在没接入 auth 之前调试。
 */

interface NavItem {
  to: string;
  label: string;
  /** 精确匹配；用于 /admin 避免被 /admin/auctions 命中 */
  end?: boolean;
}

const NAV_ITEMS: NavItem[] = [
  { to: '/admin', label: '仪表盘', end: true },
  { to: '/admin/auctions', label: '拍卖管理' },
  { to: '/admin/auctions/new', label: '新建拍卖' },
  { to: '/admin/orders', label: '订单管理' },
];

const sidebarLinkStyle: React.CSSProperties = {
  display: 'block',
  padding: '10px 16px',
  color: '#333',
  textDecoration: 'none',
  fontSize: 14,
  borderRadius: 4,
  margin: '2px 8px',
};

const sidebarLinkActiveStyle: React.CSSProperties = {
  ...sidebarLinkStyle,
  backgroundColor: '#1677ff',
  color: '#fff',
  fontWeight: 600,
};

export function AdminLayout() {
  const location = useLocation();
  const [currentUserId, setCurrentUserId] = useState<number | null>(null);

  useEffect(() => {
    try {
      const raw = localStorage.getItem('current_user_id');
      if (raw && /^\d+$/.test(raw)) setCurrentUserId(Number(raw));
    } catch {
      // ignore
    }
  }, []);

  return (
    <div
      className="admin-layout"
      style={{
        display: 'flex',
        minHeight: '100vh',
        backgroundColor: '#f5f5f5',
        fontFamily:
          '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", "Microsoft YaHei", sans-serif',
      }}
    >
      <aside
        style={{
          width: 220,
          backgroundColor: '#fff',
          borderRight: '1px solid #e8e8e8',
          display: 'flex',
          flexDirection: 'column',
        }}
      >
        <div
          style={{
            padding: '20px 16px',
            borderBottom: '1px solid #e8e8e8',
          }}
        >
          <div style={{ fontSize: 18, fontWeight: 700, color: '#1677ff' }}>
            直播拍卖后台
          </div>
          <div
            style={{
              fontSize: 12,
              color: '#999',
              marginTop: 4,
            }}
          >
            {currentUserId != null
              ? `主播/管理员 #${currentUserId}`
              : '未设置 current_user_id'}
          </div>
        </div>

        <nav style={{ padding: '12px 0', flex: 1 }}>
          {NAV_ITEMS.map((item) => {
            // /admin/auctions/new 也归在"拍卖管理"分类下，但作为独立按钮更直观
            if (item.to === '/admin/auctions') {
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end
                  style={({ isActive }) =>
                    isActive ? sidebarLinkActiveStyle : sidebarLinkStyle
                  }
                >
                  {item.label}
                </NavLink>
              );
            }
            return (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                style={({ isActive }) =>
                  isActive ? sidebarLinkActiveStyle : sidebarLinkStyle
                }
              >
                {item.label}
              </NavLink>
            );
          })}
        </nav>

        <div
          style={{
            padding: 12,
            fontSize: 11,
            color: '#999',
            borderTop: '1px solid #e8e8e8',
            textAlign: 'center',
          }}
        >
          v1 demo · {location.pathname}
        </div>
      </aside>

      <main
        style={{
          flex: 1,
          padding: 24,
          overflow: 'auto',
        }}
      >
        <Outlet />
      </main>
    </div>
  );
}

export default AdminLayout;
