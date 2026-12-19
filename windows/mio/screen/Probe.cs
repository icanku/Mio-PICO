using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Automation;

namespace MioPoint
{
    // A hit contains only our own vocabulary and screen geometry. No UIA object
    // or arbitrary text escapes the worker that observed the element.
    internal sealed class Hit
    {
        public string App, Kind, Label, Hint;
        public Rectangle Bounds;
        public IntPtr Window;
        internal int Pid;
        internal string KeyId;
        internal int[] Runtime;
        internal readonly Stopwatch Seen=Stopwatch.StartNew();
        internal int Used;
    }

    internal static class Probe
    {
        [StructLayout(LayoutKind.Sequential)]
        private struct Rect32 { public int Left, Top, Right, Bottom; }
        [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] private static extern IntPtr WindowFromPoint(Point point);
        [DllImport("user32.dll")] private static extern IntPtr GetAncestor(IntPtr hwnd, uint flag);
        [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hwnd);
        [DllImport("user32.dll")] private static extern bool IsIconic(IntPtr hwnd);
        [DllImport("user32.dll")] private static extern bool GetWindowRect(IntPtr hwnd, out Rect32 r);
        [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hwnd, out int pid);
        private const uint GA_ROOT = 2;

        internal static string AppName(string processName)
        {
            switch ((processName ?? "").ToLowerInvariant())
            {
                case "msedge": return "Microsoft Edge";
                case "chrome": return "Google Chrome";
                case "firefox": return "Firefox";
                case "notepad": return "记事本";
                case "calculator":
                case "calculatorapp": return "计算器";
                case "miopoint": return "米欧";
                default: return null;
            }
        }

        // Match complete labels only. Never parse a caption, URL or file name.
        private static readonly Dictionary<string, string> Hints =
            new Dictionary<string, string>(StringComparer.Ordinal) {
                {"生成图表", "把所选表格画成图，先看预览。"},
                {"制图", "查看表格的图形、合计和峰值。"},
                {"统计文本", "统计所选文本的字符数和行数。"},
                {"统计", "查看统计结果。"},
                {"移到左边", "将结果面板移到左边。"},
                {"移到右边", "将结果面板移到右边。"},
                {"放左侧", "把结果放在工作台左侧。"},
                {"放右侧", "把结果放在工作台右侧。"},
                {"准备保存", "查看保存位置和预览，核对后再决定。"},
                {"取消", "放弃本次操作。"},
                {"指向讲解", "开启或退出控件说明。"},
                {"怎么做", "查看下一步该点哪个按钮。"},
                {"怎么保存", "查看保存结果的操作提示。"},
                {"我来接手", "中止米欧的后续操作，保留已有预览。"},
                {"后退", "返回之前浏览的页面。"},
                {"前进", "回到后退之前的页面。"},
                {"刷新", "重新加载当前内容。"},
                {"重新加载", "重新加载当前页面。"},
                {"新建标签页", "打开一个新的标签页。"},
                {"下一页", "显示下一页内容。"},
                {"上一页", "显示上一页内容。"},
                {"复制", "将选中的内容复制到剪贴板。"},
                {"撤销", "撤回最近一次可撤销的编辑。"},
                {"查找", "在当前内容中查找文字。"},
                {"关闭", "关闭当前项目，先检查是否有未保存内容。"},
                {"最小化", "将窗口收至任务栏。"},
                {"最大化", "将窗口扩大到可用屏幕区域。"}
            };

        internal static Hit Describe(string role, string name)
        {
            string kind, hint;
            switch (role)
            {
                case "Button": kind = "按钮"; hint = "查看按钮上的文字，确认用途后再操作。"; break;
                case "MenuItem": kind = "菜单项"; hint = "可打开子菜单或执行对应命令。"; break;
                case "TabItem": kind = "标签页"; hint = "切换到这个标签页。"; break;
                case "CheckBox": kind = "复选框"; hint = "切换该选项的勾选状态。"; break;
                case "RadioButton": kind = "单选项"; hint = "在同一组选项中选中这一项。"; break;
                case "Hyperlink": kind = "链接"; hint = "先检查目标地址，再决定是否打开。"; break;
                default: return null;
            }
            string known;
            if ((role == "Button" || role == "MenuItem") && name != null &&
                name.Length <= 16 && Hints.TryGetValue(name, out known))
                return new Hit { Kind = kind, Label = name, Hint = known };
            return new Hit { Kind = kind, Label = kind, Hint = hint };
        }

        private static string Role(ControlType type)
        {
            if (type == ControlType.Button) return "Button";
            if (type == ControlType.TabItem) return "TabItem";
            if (type == ControlType.MenuItem) return "MenuItem";
            if (type == ControlType.CheckBox) return "CheckBox";
            if (type == ControlType.RadioButton) return "RadioButton";
            if (type == ControlType.Hyperlink) return "Hyperlink";
            return null;
        }

        // All coordinates are physical desktop pixels, including negative monitor origins.
        // Range-check before rounding/casting, and reject a provider's panel-sized "button".
        internal static Rectangle Clip(Point p, Rectangle window, double x, double y, double width, double height)
        {
            double right = (double)window.X + window.Width, bottom = (double)window.Y + window.Height;
            if (window.Width <= 0 || window.Height <= 0 || right > int.MaxValue || bottom > int.MaxValue ||
                !(width >= 2 && width <= 1800 && height >= 2 && height <= 640) ||
                !(x >= int.MinValue && y >= int.MinValue && x + width <= int.MaxValue && y + height <= int.MaxValue) ||
                !(p.X >= x && p.Y >= y && p.X < x + width && p.Y < y + height) ||
                !window.Contains(p) || width * height > (double)window.Width * window.Height * 0.45)
                return Rectangle.Empty;
            int l = (int)Math.Max(window.X, Math.Floor(x));
            int t = (int)Math.Max(window.Y, Math.Floor(y));
            int r = (int)Math.Min(right, Math.Ceiling(x + width));
            int b = (int)Math.Min(bottom, Math.Ceiling(y + height));
            if (r - l < 2 || b - t < 2) return Rectangle.Empty;
            return Rectangle.FromLTRB(l, t, r, b);
        }

        private static bool CurrentWindow(Point p, IntPtr hwnd, out int pid, out Rectangle bounds)
        {
            pid = 0;
            bounds = Rectangle.Empty;
            Rect32 raw;
            if (hwnd == IntPtr.Zero || GetForegroundWindow() != hwnd ||
                !IsWindowVisible(hwnd) || IsIconic(hwnd) ||
                GetAncestor(WindowFromPoint(p), GA_ROOT) != hwnd ||
                GetWindowThreadProcessId(hwnd, out pid) == 0 || pid <= 0 ||
                !GetWindowRect(hwnd, out raw) || raw.Right <= raw.Left || raw.Bottom <= raw.Top ||
                (long)raw.Right - raw.Left > int.MaxValue || (long)raw.Bottom - raw.Top > int.MaxValue)
                return false;
            bounds = Rectangle.FromLTRB(raw.Left, raw.Top, raw.Right, raw.Bottom);
            return bounds.Contains(p);
        }

        private static string ProcessName(int pid)
        {
            using (Process proc = Process.GetProcessById(pid)) return proc.ProcessName;
        }

        internal static string Key(string id){
            if(id!=null && id.Length==10 && id.StartsWith("num") && id.EndsWith("Button") && id[3]>='0' && id[3]<='9')
                return id.Substring(3,1);
            switch(id){
                case "plusButton":return "加";
                case "minusButton":return "减";
                case "multiplyButton":return "乘";
                case "divideButton":return "除";
                case "equalButton":return "等于";
                case "decimalSeparatorButton":return "小数点";
                default:return null;
            }
        }
        internal static bool Eligible(Hit h){
            return h!=null && h.App=="计算器" && h.Kind=="按钮" && Key(h.KeyId)!=null && Key(h.KeyId)==h.Label &&
                h.Pid>0 && h.Runtime!=null && h.Runtime.Length>0 && h.Window!=IntPtr.Zero && h.Seen.ElapsedMilliseconds<30000 && h.Used==0;
        }
        internal static string Press(Hit h,System.Threading.CancellationToken token) {
            const string stale="按键已变化、不可用或超时，请重新指向。";
            if(!Eligible(h)||System.Threading.Interlocked.Exchange(ref h.Used,1)!=0)return stale;
            try{
                int pid;
                GetWindowThreadProcessId(h.Window,out pid);
                if(pid!=h.Pid||AppName(ProcessName(pid))!="计算器"||!IsWindowVisible(h.Window)||IsIconic(h.Window))return stale;
                var root=AutomationElement.FromHandle(h.Window);
                var button=root.FindFirst(TreeScope.Descendants,new PropertyCondition(AutomationElement.AutomationIdProperty,h.KeyId));
                if(button==null||!System.Linq.Enumerable.SequenceEqual(button.GetRuntimeId(),h.Runtime))return stale;
                var cur=button.Current;
                var box=cur.BoundingRectangle;
                if(cur.ProcessId!=pid||cur.ControlType!=ControlType.Button||cur.IsOffscreen||cur.IsPassword||!cur.IsEnabled||
                    Math.Abs(box.Left-h.Bounds.Left)>1 || Math.Abs(box.Top-h.Bounds.Top)>1 ||
                    Math.Abs(box.Width-h.Bounds.Width)>2||Math.Abs(box.Height-h.Bounds.Height)>2)return stale;
                object pattern;
                if(!button.TryGetCurrentPattern(InvokePattern.Pattern,out pattern)||token.IsCancellationRequested||h.Seen.ElapsedMilliseconds>=30000)return stale;
                ((InvokePattern)pattern).Invoke();
                return "已向计算器提交一次「"+h.Label+"」。请核对计算器显示。";
            }catch{return "无法核实是否已执行，请先检查计算器。不会自动重试。";}
        }
        // Call only on a dedicated MTA worker. Read just the pointed element.
        internal static Hit Inspect(Point p, IntPtr expectedWindow, bool region = false)
        {
            try
            {
                int pid;
                Rectangle window;
                if (!CurrentWindow(p, expectedWindow, out pid, out window)) return null;
                string process = ProcessName(pid).ToLowerInvariant();
                string app = AppName(process);
                if (app == null) return null;
                if (process == "miopoint")
                {
                    using (Process self = Process.GetCurrentProcess()) if (self.Id != pid) return null;
                }
                AutomationElement item = AutomationElement.FromPoint(new System.Windows.Point(p.X, p.Y));
                if (item == null) return null;
                AutomationElement.AutomationElementInformation info = item.Current;
                int provider = info.ProcessId;
                bool browser = process == "msedge" || process == "chrome" || process == "firefox";
                if (provider <= 0 || (provider != pid && (!browser ||
                    !String.Equals(ProcessName(provider), process, StringComparison.OrdinalIgnoreCase)))) return null;
                string role = Role(info.ControlType);
                if (info.IsPassword || info.IsOffscreen || !info.IsEnabled) return null;
                bool surface = region && role == null && (info.ControlType==ControlType.Text ||
                    info.ControlType==ControlType.Pane || info.ControlType==ControlType.Image ||
                    info.ControlType==ControlType.Document || info.ControlType==ControlType.Group ||
                    info.ControlType==ControlType.DataItem || info.ControlType==ControlType.Custom);
                if(!surface && (role==null || !info.IsControlElement || (process=="miopoint" && role!="Button"))) return null;
                IntPtr native = new IntPtr(info.NativeWindowHandle);
                if (native != IntPtr.Zero && ((!surface && native == expectedWindow) ||
                    GetAncestor(native, GA_ROOT) != expectedWindow)) return null;
                System.Windows.Rect box = info.BoundingRectangle;
                Rectangle clipped = Clip(p, window, box.X, box.Y, box.Width, box.Height);
                if(surface) {
                    if(!box.Contains(new System.Windows.Point(p.X,p.Y))) return null;
                    clipped=new Rectangle(p.X,p.Y,1,1);
                }
                if (clipped.IsEmpty) return null;
                Hit result = surface ? new Hit {Kind="区域",Label="局部内容",Hint="请核对裁剪范围。"} :
                    Describe(role, role == "Button" || role == "MenuItem" ? info.Name : null);
                int after;
                Rectangle current;
                if (!CurrentWindow(p, expectedWindow, out after, out current) ||
                    pid != after || window != current) return null;
                if(region && app=="计算器" && role=="Button" && Key(info.AutomationId)!=null) {
                    result.KeyId=info.AutomationId;
                    result.Runtime=item.GetRuntimeId();
                    result.Pid=pid;
                    result.Label=Key(result.KeyId);
                    result.Hint="确认后仅按一次这个计算器按键。";
                }
                result.Window = expectedWindow;
                result.App = app;
                result.Bounds = clipped;
                return result;
            }
            catch (Exception)
            {
                // UIA providers may disappear or be inaccessible. Do not expose their errors.
                return null;
            }
        }
    }
}
