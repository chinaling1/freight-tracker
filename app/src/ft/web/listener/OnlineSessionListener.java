package ft.web.listener;  // 包声明：Web 层

import ft.web.support.Web;

import java.util.Collections;  // 导入 Collections：创建线程安全 Set
import java.util.Map;  // 导入 Map：取 Session 里的用户
import java.util.Set;  // 导入 Set：在线用户集合
import java.util.concurrent.ConcurrentHashMap;  // 导入 ConcurrentHashMap：并发容器

import javax.servlet.http.HttpSession;  // 导入 HttpSession：会话对象
import javax.servlet.http.HttpSessionAttributeListener;  // 导入属性监听接口
import javax.servlet.http.HttpSessionBindingEvent;  // 导入属性事件：新增/移除/替换
import javax.servlet.http.HttpSessionEvent;  // 导入会话事件：创建/销毁
import javax.servlet.http.HttpSessionListener;  // 导入会话监听接口

/**
 * 在线用户统计（Listener 实现，加分项）。
 *
 * - HttpSessionListener：会话创建/销毁时维护在线会话计数；
 * - HttpSessionAttributeListener：登录属性写入/移除时维护「在线用户」集合（按用户去重）。
 * 结果通过 application 域暴露给 JSP：${applicationScope.ftOnlineCount} / ${applicationScope.ftOnlineUsers}
 */
public final class OnlineSessionListener implements HttpSessionListener, HttpSessionAttributeListener {  // 类：在线会话数与在线用户数统计（Listener 加分项）

    private static final Map<String, HttpSession> SESSIONS = new ConcurrentHashMap<String, HttpSession>();  // 会话表：sessionId → HttpSession
    private static final Set<String> USERS = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());  // 在线用户 id 集合（同一用户多会话只算一次）

    public void sessionCreated(HttpSessionEvent e) {  // 功能：会话创建时登记并刷新统计
        SESSIONS.put(e.getSession().getId(), e.getSession());  // 把新会话放进会话表
        publish(e.getSession());  // 刷新 application 域统计值
    }  // 结束 sessionCreated

    public void sessionDestroyed(HttpSessionEvent e) {  // 功能：会话销毁时移除会话并刷新统计
        SESSIONS.remove(e.getSession().getId());  // 从会话表移除
        Object u = e.getSession().getAttribute(Web.SESSION_USER);  // 取销毁会话中的登录用户
        if (u instanceof Map) {  // 只有登录会话才需要处理用户去重
            String id = String.valueOf(((Map<?, ?>) u).get("id"));  // 取用户 id
            boolean stillOnline = false;  // 标记该用户是否还有其它在线会话
            for (HttpSession s : SESSIONS.values()) {  // 遍历剩余会话
                Object o = s.getAttribute(Web.SESSION_USER);  // 读其它会话的登录用户
                if (o instanceof Map && id.equals(String.valueOf(((Map<?, ?>) o).get("id")))) {  // 同一用户仍有会话在线
                    stillOnline = true;  // 标记仍在线
                    break;  // 找到即可停止遍历
                }  // 结束会话遍历
            }  // 遍历结束
            if (!stillOnline) USERS.remove(id);  // 该用户已无任何会话才从在线集合移除
        }  // 用户处理结束
        publish(e.getSession());  // 刷新统计
    }  // 结束 sessionDestroyed

    public void attributeAdded(HttpSessionBindingEvent e) {  // 功能：登录属性写入时把用户加入在线集合
        if (Web.SESSION_USER.equals(e.getName()) && e.getValue() instanceof Map) {  // 只处理登录用户属性且值必须是 Map
            USERS.add(String.valueOf(((Map<?, ?>) e.getValue()).get("id")));  // 按用户 id 去重加入
            publish(e.getSession());  // 刷新统计
        }  // 结束 attributeAdded 的 if
    }  // 结束 attributeAdded

    public void attributeRemoved(HttpSessionBindingEvent e) {  // 功能：登录属性移除时把用户移出在线集合
        if (Web.SESSION_USER.equals(e.getName()) && e.getValue() instanceof Map) {  // 只处理登录用户属性
            USERS.remove(String.valueOf(((Map<?, ?>) e.getValue()).get("id")));  // 按用户 id 移除
            publish(e.getSession());  // 刷新统计
        }  // 结束 attributeRemoved 的 if
    }  // 结束 attributeRemoved

    public void attributeReplaced(HttpSessionBindingEvent e) { }  // 属性被替换（重新登录）不改变在线集合

    private void publish(HttpSession s) {  // 功能：把会话数/在线用户数写进 application 供 JSP 读取
        if (s == null) return;  // 会话为空直接返回
        s.getServletContext().setAttribute("ftOnlineSessions", SESSIONS.size());  // 在线会话数
        s.getServletContext().setAttribute("ftOnlineCount", USERS.size());  // 在线用户数
    }  // 结束 publish

    public static int onlineUsers() { return USERS.size(); }  // 对外查询：当前在线用户数
    public static int onlineSessions() { return SESSIONS.size(); }  // 对外查询：当前在线会话数
}  // 结束监听器
