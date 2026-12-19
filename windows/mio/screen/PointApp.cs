using System;
using System.Drawing;
using System.Threading;
using System.Windows.Forms;
using System.Runtime.InteropServices;
using System.Diagnostics;

namespace MioPoint {
    internal static class Native {
        [DllImport("user32.dll")] internal static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] internal static extern bool GetCursorPos(out Point point);
        [DllImport("user32.dll")] internal static extern bool SetProcessDpiAwarenessContext(IntPtr context);
        [DllImport("user32.dll")] internal static extern bool SetProcessDPIAware();
        [DllImport("user32.dll")] internal static extern uint GetDpiForWindow(IntPtr window);
        [DllImport("user32.dll")] internal static extern bool RegisterHotKey(IntPtr hwnd,int id,uint mods,uint key);
        [DllImport("user32.dll")] internal static extern bool UnregisterHotKey(IntPtr hwnd,int id);
        [DllImport("user32.dll")] internal static extern bool GetWindowRect(IntPtr hwnd, out RECT rect);
        [StructLayout(LayoutKind.Sequential)]
        internal struct RECT {
            public int Left,Top,Right,Bottom;
            public Rectangle Bounds {get{return Rectangle.FromLTRB(Left,Top,Right,Bottom);}}
        }
        internal static float Scale(IntPtr hwnd) {
            try {return Math.Max(1f, Math.Min(3f,GetDpiForWindow(hwnd)/96f));}
            catch (EntryPointNotFoundException) {return 1f;}
        }
    }

    // The session is deliberately short-lived. Nothing is sampled before the user starts it.
    internal sealed class Session {
        public int Epoch {get;private set;}
        public IntPtr Target {get;private set;}
        public long Expires {get;private set;}
        public bool Continuous {get;private set;}
        public bool Active {get{return Target!=IntPtr.Zero;}}
        public void Begin(IntPtr window,long now,bool continuous) {
            Epoch++; Target=window; Continuous=continuous;
            Expires=now+(continuous?30000:6500);
        }
        public void End() {Epoch++;Target=IntPtr.Zero;}
        public bool Valid(int token,IntPtr foreground,long now) {
            return Active && token==Epoch && Target==foreground && now<Expires;
        }
        public bool Current(int token,IntPtr foreground,long now,Point cursor,Hit hit) {
            return Valid(token,foreground,now) && hit!=null && hit.Window==Target &&
                hit.Bounds.Contains(cursor);
        }
    }

    internal sealed class Panel : Form {
        private readonly Stopwatch clock=Stopwatch.StartNew();
        private readonly Session session=new Session();
        private readonly Guide overlay=new Guide();
        private readonly System.Windows.Forms.Timer timer=new System.Windows.Forms.Timer();
        private readonly Label status=new Label(), shortcut=new Label();
        private readonly Button start=new Button(), stop=new Button();
        private readonly Button capture=new Button(), sample=new Button();
        private bool visionKey, grabbing;
        private Review preview;
        private bool registered,emergency,inFlight;
        private Point anchor;
        private Rectangle windowBounds,shown;
        private long armAt,nextRead,hideAt,deadline;
        private int seconds=-1;
        private static Color Blue=Color.FromArgb(47,76,195);
        private static Color Ink=Color.FromArgb(19,41,74);
        private static Color Mist=Color.FromArgb(232,241,253);

        private void Add(Control c, string title, int x,int y,int w,int h,float size,bool bold,Color fill, Color fg) {
            c.Text=title;
            c.Font=new Font("Microsoft YaHei UI",size,bold?FontStyle.Bold:FontStyle.Regular,GraphicsUnit.Pixel);
            c.SetBounds(x,y,w,h);
            c.BackColor=fill;
            c.ForeColor=fg;
            Button b=c as Button;
            if(b!=null) {
                b.FlatStyle=FlatStyle.Flat;
                b.FlatAppearance.BorderSize=0;
                b.Cursor=Cursors.Hand;
            }
            Label label=c as Label;
            if(label!=null) {label.TextAlign=ContentAlignment.MiddleLeft;label.Padding=new Padding(8,0,6,0);}
            Controls.Add(c);
        }

        internal Action<string> ShareAnswer {get;set;}
        internal string InitialQuestion {get;set;}
        public Panel(bool compact=false) {
            Text="Mio  ·  Windows 视觉助手 0.7.2";
            StartPosition=FormStartPosition.CenterScreen;
            FormBorderStyle=FormBorderStyle.FixedSingle;
            MaximizeBox=false;
            BackColor=Color.White;
            AutoScaleMode=AutoScaleMode.None;
            ClientSize=new Size(544,576);
            Add(new Label(),"",0,0,544,52,17,true,Ink,Color.White);
            Label brand=new Label();
            Add(brand,"Mio    /    视觉助手  0.7.2",20,0,395,52,18,true,Ink,Color.White);
            brand.BringToFront();
            Label badge=new Label();
            Add(badge,"只读",457,11,61,30,15,true,Color.FromArgb(39,71,94),Color.FromArgb(135,246,220));
            badge.TextAlign=ContentAlignment.MiddleCenter;
            badge.BringToFront();
            Add(new Label(),"指向按钮，了解它的作用",20,65,506,44,24,true,Color.White,Ink);
            Add(shortcut,"",20,110,505,56,15,false,Color.White,Ink);
            Add(status,"  未开启   ·   可先用下方按钮练习",26,177,492,59,15,true,
                Color.FromArgb(224,248,243),Color.FromArgb(3,103,87));
            Button example=new Button();
            Add(example,"生成图表",26,250,151,55,17,true,Mist,Ink);
            Add(start,"5 秒后开始讲解",191,250,196,55,17,true,Blue,Color.White);
            Add(stop,"停止",401,250,117,55,17,true,Color.FromArgb(255,234,228),Color.FromArgb(154,56,27));
            Add(new Label(),"上方仅讲解控件，持续 30 秒。绿色框不拦截点击。",20,311,506,35,15,false,Color.White,Ink);
            Add(new Label(),"局部识图   /   本机模型或 Codex 在线",20,356,506,37,19,true,Color.White,Ink);
            Add(capture,"5 秒后截取一次",26,402,239,55,17,true,Color.FromArgb(0,111,101),Color.White);
            Add(sample,"用练习图体验",278,402,240,55,17,true,Mist,Ink);
            Add(new Label(),"倒计时内切到目标窗口，指向要解释的内容并停稳。\n核对截图后输入问题，选「本机分析」或「问 Codex」。\n在线发送需再次确认。米欧只提供建议，不替你点击。",20,472,506,90,15,false,Mist,Ink);
            capture.Click+=delegate {
                End("准备截取指针周围的画面。");
                grabbing=true; armAt=clock.ElapsedMilliseconds+5000;
                start.Enabled=capture.Enabled=false; seconds=-1;
            };
            sample.Click+=delegate {
                End("仅使用随附练习图。");
                using(var crop=Vision.Practice())
                    ShowPreview(crop,new Point(101,192),new Hit {App="米欧",Label="生成图表",Kind="按钮"},true);
            };
            example.Click+=delegate {if(!session.Active && armAt==0) SetStatus("这是练习按钮。它不会创建文件或生成图表。");};
            start.Click+=delegate {
                End("请切到目标窗口。5 秒后锁定当时的前台窗口。");
                armAt=clock.ElapsedMilliseconds+5000; start.Enabled=capture.Enabled=false; seconds=-1;
            };
            stop.Click+=delegate {End("已停止。不会继续读取控件。");};
            KeyPreview=true;
            KeyDown+=delegate(object sender,KeyEventArgs e){if(e.KeyCode==Keys.Escape) End("已停止。");};
            timer.Interval=80;
            timer.Tick+=delegate {Tick();};
            ShortcutHelp(true,true);
            if(compact) {
                Text="米欧   ·   一起看";
                ClientSize=new Size(544,330);
                foreach(Control c in Controls)c.Visible=false;
                Add(new Label(),"想让我看哪里？",20,12,504,43,23,true,Color.White,Ink);
                Add(new Label(),"切到目标窗口，把鼠标停在那里。我只截取附近的一小块，\n你看过预览再决定是否分析。也可以先用练习图。",20,58,506,66,15,false,Color.White,Ink);
                status.SetBounds(26,130,492,56);status.Visible=true;
                SetStatus("还没截图。请先避开私人消息和密码。");
                capture.SetBounds(26,200,240,52);capture.Visible=true;
                sample.SetBounds(278,200,240,52);sample.Visible=true;
                stop.SetBounds(26,264,492,44);stop.Visible=true;stop.Text="停止并返回对话";
                stop.Click+=delegate {Close();};
            }
            var workArea=Screen.FromHandle(Handle).WorkingArea;
            float scale=Math.Min(Native.Scale(Handle),Math.Min((workArea.Height-65f)/ClientSize.Height,
                (workArea.Width-36f)/ClientSize.Width));
            if(scale>1) {
                Scale(new SizeF(scale,scale));
                foreach(Control c in Controls) c.Font=new Font(c.Font.FontFamily,c.Font.Size*scale,c.Font.Style,GraphicsUnit.Pixel);
            }
        }
        private void ShortcutHelp(bool once,bool halt) {
            shortcut.Text=(once?"光标停在「生成图表」上，按 Ctrl + Alt + F8 讲解一次。":"单次讲解快捷键不可用，请使用下方蓝色按钮。")+
                "\n"+(visionKey?"Ctrl + Alt + F7 截取一次。":"用下方按钮截取。")+(halt?"Ctrl + Alt + F9 停止。":"点「停止」结束。");
        }
        protected override void OnShown(EventArgs e) {
            base.OnShown(e);
            visionKey=Native.RegisterHotKey(Handle,7,0x4003,(uint)Keys.F7);
            registered=Native.RegisterHotKey(Handle,8,0x4003,(uint)Keys.F8);
            emergency=Native.RegisterHotKey(Handle,9,0x4003,(uint)Keys.F9);
            ShortcutHelp(registered,emergency);
            timer.Start();
        }
        protected override void WndProc(ref Message m) {
            if(m.Msg==0x312) {
                if(preview!=null) {
                    if((int)m.WParam==9 && emergency) preview.Close();
                    return;
                }
                if((int)m.WParam==7 && visionKey) Begin(false,true);
                if((int)m.WParam==8 && registered) Begin(false);
                if((int)m.WParam==9 && emergency) End("已停止。不会继续读取控件。");
                return;
            }
            base.WndProc(ref m);
        }
        protected override void OnFormClosed(FormClosedEventArgs e) {
            session.End();
            timer.Stop();
            timer.Dispose();
            if(visionKey) Native.UnregisterHotKey(Handle,7);
            if(registered) Native.UnregisterHotKey(Handle,8);
            if(emergency) Native.UnregisterHotKey(Handle,9);
            overlay.Dispose();
            base.OnFormClosed(e);
        }
        private void SetStatus(string text) {status.Text=text;}
        internal void DescribeHit(Hit hit) {
            if(hit.App=="米欧" && hit.Label=="生成图表")
                hit.Hint="练习按钮。请在工作台选表格制图。";
            SetStatus(hit.App+"   ·   "+hit.Label+"   /   "+hit.Hint);
        }
        private void ClearGuide() {
            overlay.Hide(); shown=Rectangle.Empty;
        }
        private void End(string message) {
            session.End(); armAt=0; start.Enabled=capture.Enabled=true;grabbing=false;
            ClearGuide(); SetStatus(message);
        }
        private void Begin(bool continuous,bool vision=false) {
            End("准备识别前台窗口。");
            grabbing=vision;
            IntPtr window=Native.GetForegroundWindow();
            Native.RECT rect;
            if(window==IntPtr.Zero || !Native.GetWindowRect(window,out rect) || !Native.GetCursorPos(out anchor)) {
                End("未找到前台窗口，请重新尝试。");return;
            }
            long now=clock.ElapsedMilliseconds;
            windowBounds=rect.Bounds;
            session.Begin(window,now,continuous);
            nextRead=now+(continuous?420:0);
            start.Enabled=capture.Enabled=false;
            SetStatus(vision?"正在核对截图位置…":continuous?"已开启 30 秒。请将光标停在目标控件上。":"正在识别指针下的控件…");
        }
        private void ShowPreview(Bitmap pixels,Point p,Hit hit,bool example) {
            Vision.ApplyPracticeHint(hit);
            using(var dialog=new Review(pixels,p,hit,example)) {
                bool shared=false;
                if(ShareAnswer!=null) dialog.Connect(InitialQuestion,delegate(string note){ShareAnswer(note);shared=true;});
                preview=dialog;
                try {dialog.ShowDialog(this);}
                finally {preview=null;End("预览已关闭。本次不会继续识别。");}
                if(shared) Close();
            }
        }
        private void CaptureOnce(Point p,Hit hit) {
            var crop=Vision.Crop(p,windowBounds,Screen.FromPoint(p).Bounds);
            if(crop.IsEmpty) {End("指针不在可用窗口内。");return;}
            try {
                using(var image=new Bitmap(crop.Width,crop.Height,System.Drawing.Imaging.PixelFormat.Format24bppRgb)) {
                    if(Native.GetForegroundWindow()!=hit.Window) {End("窗口已切换。");return;}
                    using(var g=Graphics.FromImage(image))
                        g.CopyFromScreen(crop.Location,Point.Empty,crop.Size,CopyPixelOperation.SourceCopy);
                    Native.RECT current;
                    if(Native.GetForegroundWindow()!=hit.Window || !Native.GetWindowRect(hit.Window,out current) ||
                       current.Bounds!=windowBounds) {End("窗口已变化，已丢弃本次截图。");return;}
                    End("核对局部预览后再决定。");
                    ShowPreview(image,new Point(p.X-crop.X,p.Y-crop.Y),hit,false);
                }
            }catch(Exception) {End("无法截取该区域。请检查显示器和目标窗口。");}
        }
        private void Tick() {
            long now=clock.ElapsedMilliseconds;
            if(armAt>0) {
                if(now>=armAt) Begin(!grabbing,grabbing);
                else {
                    int s=(int)((armAt-now+999)/1000);
                    if(s!=seconds) {seconds=s;SetStatus(s+(grabbing?" 秒后截取一次，请指向目标。":" 秒后开始。请切到目标窗口。"));}
                    return;
                }
            }
            if(!session.Active) return;
            Point p;
            Native.RECT rect;
            if(!session.Valid(session.Epoch,Native.GetForegroundWindow(),now) ||
               !Native.GetCursorPos(out p) || !Native.GetWindowRect(session.Target,out rect) ||
               windowBounds!=rect.Bounds) {
                End("已停止。讲解到期或目标窗口已改变。");return;
            }
            if(!shown.IsEmpty) {
                if(now<hideAt && shown.Contains(p)) return;
                if(!session.Continuous) {End("单次讲解已结束。");return;}
                ClearGuide();anchor=p;nextRead=now+400;
            }
            if(inFlight) {
                if(now>=deadline) End("控件响应较慢，本次已停止。请稍后重试。");
                return;
            }
            if(session.Continuous && (Math.Abs(p.X-anchor.X)>7 || Math.Abs(p.Y-anchor.Y)>7)) {
                anchor=p;nextRead=now+400;
            }
            if(now<nextRead) return;
            if(grabbing && (Math.Abs(p.X-anchor.X)>8 || Math.Abs(p.Y-anchor.Y)>8)) {
                End("指针移动过大，已取消截图。");return;
            }
            Inspect(grabbing?anchor:p,now);
        }
        private void Inspect(Point point,long now) {
            int token=session.Epoch;
            bool vision=grabbing;
            IntPtr target=session.Target;
            deadline=now+1800;
            inFlight=true;
            Thread worker=new Thread(delegate() {
                Hit hit=null;
                try { hit=Probe.Inspect(point,target,vision); }
                catch(Exception) { /* Unsupported or inaccessible provider. */ }
                try {
                    BeginInvoke((Action)delegate {
                        inFlight=false;
                        if(IsDisposed || token!=session.Epoch) return;
                        Point p;
                        Native.RECT rect;
                        long at=clock.ElapsedMilliseconds;
                        IntPtr active=Native.GetForegroundWindow();
                        if(at>=deadline || !session.Valid(token,active,at) || !Native.GetCursorPos(out p) ||
                           !Native.GetWindowRect(active,out rect) || rect.Bounds!=windowBounds) {
                            End("目标窗口已改变或读取超时。本次已停止。");return;
                        }
                        if(vision) {
                            if(!session.Current(token,active,at,point,hit) || Math.Abs(point.X-p.X)>8 || Math.Abs(point.Y-p.Y)>8) {
                                End("未截取。请停稳指针，避开输入框及不支持的应用。");return;
                            }
                            CaptureOnce(point,hit);return;
                        }
                        if(!session.Current(token,active,at,p,hit)) {
                            if(!session.Continuous) {End("未识别到可讲解的控件，请指向按钮或标签。");return;}
                            SetStatus("未识别，请换一个控件。切换窗口将停止讲解。");
                            nextRead=at+880;
                            return;
                        }
                        shown=hit.Bounds;
                        hideAt=at+(session.Continuous?2800:4200);
                        DescribeHit(hit);
                        overlay.ShowHit(hit,p,Native.Scale(active));
                    });
                } catch(InvalidOperationException) {}
            });
            worker.IsBackground=true;
            worker.SetApartmentState(ApartmentState.MTA);
            worker.Start();
        }
    }

    internal static class Program {
        [STAThread]
        private static int Main(string[] args) {
            bool check=args.Length==1 && args[0]=="--check";
            if(args.Length==1 && args[0]=="--send-practice-to-codex") {
                Console.OutputEncoding=System.Text.Encoding.UTF8;
                return Online.Check();
            }
            if(args.Length==1 && args[0]=="--check-vision") {
                Console.OutputEncoding=System.Text.Encoding.UTF8;
                return Review.CheckModel();
            }
#if COMPANION
            bool talk=args.Length==1 && (args[0]=="--talk" || args[0]=="--preview-talk");
            if(args.Length==1 && args[0]=="--check-desktop")return Companion.DesktopCheck();
            if(args.Length==1 && args[0]=="--check-talk") return Companion.Check();
#else
            bool talk=false;
#endif
            if(args.Length!=0 && !check && !talk) return 2;
            try {
                if(!Native.SetProcessDpiAwarenessContext(new IntPtr(-4))) Native.SetProcessDPIAware();
            } catch(EntryPointNotFoundException) {Native.SetProcessDPIAware();}
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
#if COMPANION
            if(args.Length==1 && args[0]=="--preview-talk")return Companion.Preview();
#endif
            if(check) return Checks.Run();
            bool acquired;
#if COMPANION
            if(talk) {
                using(var lockTalk=new Mutex(true,@"Local\MioTalk08",out acquired)){
                    if(acquired) Application.Run(new Companion());
                }
                return 0;
            }
#endif
            using(var marker=new Mutex(true,@"Local\MioPoint-07",out acquired)) {
                if(!acquired) {Console.WriteLine("已有指向讲解窗口。");return 0;}
                Application.Run(new Panel());
            }
            return 0;
        }
    }
}
