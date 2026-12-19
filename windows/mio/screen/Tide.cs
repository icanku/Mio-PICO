using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;
using System.Diagnostics;

namespace MioPoint {
    internal static class Aurora {
        // One continuous field shared by all controls. Compute only at window creation.
        internal static Bitmap Scene(){
            var sea=new Bitmap(980,640);
            var data=sea.LockBits(new Rectangle(0,0,980,640),System.Drawing.Imaging.ImageLockMode.WriteOnly,System.Drawing.Imaging.PixelFormat.Format32bppArgb);
            var row=new byte[data.Stride];
            var rng=new Random(37);
            for(int y=0;y<640;y++){
                double v=y/640.0;
                for(int x=0;x<980;x++){
                    double t=Light(x,y,172,192,178,190),b=Light(x,y,32,32,260,204),
                        l=Light(x,y,302,339,158,152),h=Light(x,y,183,295,138,135),
                        f=Light(x,y,670,626,316,202),glass=1/(1+Math.Exp((380-x)/28.0)),
                        shadow=Light(x,y,186,435,97,23),grain=rng.NextDouble()*1.8;
                    int i=x*4;
                    row[i+2]=(byte)(4+3*v+6*t+8*b+26*l+4*h+6*f+7*glass+grain);
                    row[i+1]=(byte)(8+9*v+36*t+22*b+14*l+24*h+16*f+9*glass+39*shadow+grain);
                    row[i]=(byte)(18+16*v+33*t+40*b+50*l+37*h+33*f+12*glass+50*shadow+grain);
                    row[i+3]=255;
                }
                System.Runtime.InteropServices.Marshal.Copy(row,0,IntPtr.Add(data.Scan0,y*data.Stride),row.Length);
            }
            sea.UnlockBits(data);
            using(var g=Graphics.FromImage(sea)){
                g.SmoothingMode=SmoothingMode.AntiAlias;
                for(int n=0;n<164;n++){
                    int x=rng.Next(980),y=rng.Next(640);float size=n%7==0?2.3f:1.4f;
                    using(var dust=new SolidBrush(Color.FromArgb(rng.Next(30,x>372?60:167),209,244,255)))g.FillEllipse(dust,x,y,size,size);
                }
                Pearl.Box(g,new Rectangle(398,547,552,68),44,Color.FromArgb(26,46,68),Color.FromArgb(64,160,213,250));
                using(var p=new Pen(Color.FromArgb(48,180,219,245)))g.DrawLine(p,657,569,657,593);
            }
            return sea;
        }
        static double Light(int x,int y,int cx,int cy,double w,double h){
            double a=(x-cx)/w,b=(y-cy)/h;return Math.Exp(-a*a-b*b);
        }
        internal static void Under(Control c,Graphics g){
            int x=0,y=0;
            while(c.Parent!=null && !(c is Form)){
                x+=c.Left;y+=c.Top;c=c.Parent;
                if(c.BackColor.A==255 && !(c is Form)){g.Clear(c.BackColor);return;}
            }
            if(c.BackgroundImage!=null)g.DrawImageUnscaled(c.BackgroundImage,-x,-y);
        }
    }
    internal enum Mood { Idle, Listening, Thinking, Speaking, Point, Confirm }
    internal sealed class Tide:Control {
        readonly Timer tick=new Timer{Interval=40};
        readonly Stopwatch time=Stopwatch.StartNew();
        readonly Bitmap ray;
        Mood mood;
        bool reduce,hover,pressed;
        internal string Message="";
        internal event Action Activated;
        internal Mood Mode {get{return mood;}set{mood=value;Invalidate();}}
        internal bool Still {get{return reduce;}set{reduce=value;Sync();Invalidate();}}
        internal void Sync(){
            var form=FindForm();
            tick.Enabled=!reduce && Visible && form!=null && form.WindowState!=FormWindowState.Minimized;
        }
        internal bool Target(Point p){
            double x=(p.X-186)/148.0,y=(p.Y-288)/128.0;
            return x*x+y*y<=1;
        }
        internal Tide(){
            DoubleBuffered=true;Size=new Size(372,640);TabStop=true;AccessibleRole=AccessibleRole.PushButton;
            AccessibleName="米欧云鳐，点击说话或打断";
            using(var stream=typeof(Tide).Assembly.GetManifestResourceStream("Mio.CloudRay.png"))
            using(var image=Image.FromStream(stream)) {
                ray=new Bitmap(308,308);
                using(var g=Graphics.FromImage(ray)){
                    g.InterpolationMode=InterpolationMode.HighQualityBicubic;
                    g.DrawImage(image,0,0,308,308);
                }
            }
            VisibleChanged+=delegate{Sync();};
            tick.Tick+=delegate{Invalidate(new Rectangle(0,91,372,408));};
            MouseMove+=delegate(object o,MouseEventArgs e){
                bool active=Target(e.Location);
                if(active!=hover){hover=active;Cursor=hover?Cursors.Hand:Cursors.Default;Invalidate();}
            };
            MouseLeave+=delegate{hover=false;Invalidate();};
            MouseClick+=delegate(object o,MouseEventArgs e){if(e.Button==MouseButtons.Left && Target(e.Location) && Activated!=null)Activated();};
            KeyDown+=delegate(object o,KeyEventArgs e){
                if(e.KeyCode==Keys.Space||e.KeyCode==Keys.Enter){e.SuppressKeyPress=true;if(!pressed && Activated!=null)Activated();pressed=true;}
            };
            KeyUp+=delegate{pressed=false;};LostFocus+=delegate{pressed=false;Invalidate();};
            GotFocus+=delegate{Invalidate();};
        }
        protected override void Dispose(bool disposing){if(disposing){tick.Dispose();ray.Dispose();}base.Dispose(disposing);}
        protected override void OnPaint(PaintEventArgs e){
            var g=e.Graphics;Aurora.Under(this,g);g.SmoothingMode=SmoothingMode.AntiAlias;
            double t=reduce?0:time.Elapsed.TotalSeconds;
            bool listen=mood==Mood.Listening;
            var tone=mood==Mood.Confirm?Color.FromArgb(255,213,151):Pearl.Mint;
            if(e.ClipRectangle.Top<80){
                Pearl.Box(g,new Rectangle(29,25,32,32),21,Color.FromArgb(28,111,234,231),Color.FromArgb(97,123,240,237));
                using(var pen=new Pen(Pearl.Mint,2.4f){StartCap=LineCap.Round,EndCap=LineCap.Round})
                    g.DrawCurve(pen,new[]{new Point(35,46),new Point(40,35),new Point(45,43),new Point(50,35),new Point(55,46)},.42f);
                Pearl.Caption(g,"Mio",new Rectangle(71,21,56,38),22,true,Color.White);
                Pearl.Box(g,new Rectangle(126,28,124,26),26,Color.FromArgb(13,240,245,255),Color.FromArgb(34,207,245,255));
                Pearl.Caption(g,"云鳐  ·  空间伙伴",new Rectangle(126,27,124,27),13,false,Color.FromArgb(195,222,239),true);
            }
            if(listen){
                for(int i=0;i<3;i++){
                    double phase=(t/2.6+i/3.0)%1;
                    float r=(float)(119+65*phase);
                    using(var p=new Pen(Color.FromArgb((int)(155*(1-phase)),i==1?Color.LightSkyBlue:tone),1.6f))
                        g.DrawEllipse(p,186-r,292-r,r*2,r*2);
                }
                for(int i=-12;i<=12;i++){
                    float a=(float)((9+9*Math.Cos(i*3.2+t*9))*(1-Math.Abs(i)/14.0)+2);
                    using(var p=new Pen(tone,2.5f){StartCap=LineCap.Round,EndCap=LineCap.Round})g.DrawLine(p,186+i*6,465-a,186+i*6,465+a);
                }
            }
            using(var p=new Pen(Color.FromArgb(Focused&&ShowFocusCues?154:hover?73:30,tone),1)){
                g.DrawArc(p,34,140,304,304,197,119);g.DrawArc(p,34,140,304,304,340,119);
                if(mood==Mood.Thinking || mood==Mood.Speaking){
                    p.Color=tone;p.Width=2;g.DrawArc(p,34,140,304,304,(float)(t*95),53);
                }
            }
            g.DrawImageUnscaled(ray,32,136+(int)(7*Math.Sin(t*1.4))-(hover&&!reduce?4:0));
            string status=listen?"聆听中  ·  再点一下停止":mood==Mood.Speaking?"正在朗读  ·  点击打断":
                mood==Mood.Confirm?"等待确认  ·  尚未执行":Message;
            if(status==""||status.StartsWith("我在呢"))status="待命中  ·  点我说话";
            int w=Math.Min(346,56+TextRenderer.MeasureText(status,Font).Width);
            int x=186-w/2;
            Pearl.Box(g,new Rectangle(x,562,w,38),38,Color.FromArgb(19,38,57),Color.FromArgb(64,tone));
            using(var glow=new SolidBrush(Color.FromArgb(32,tone)))g.FillEllipse(glow,x+13,574,14,14);
            using(var dot=new SolidBrush(tone))g.FillEllipse(dot,x+17,578,6,6);
            Pearl.Caption(g,status,new Rectangle(x+31,561,w-43,39),14,false,tone,true);
        }
    }
}
