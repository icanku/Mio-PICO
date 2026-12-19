using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace MioPoint {
    // All coordinates here are physical screen pixels. The window covers only the tip and ring.
    internal static class Layout {
        public static Rectangle Place(Rectangle work, Rectangle target, float scale) {
            int pad=Math.Max(6,(int)(12*scale));
            int width=Math.Min(work.Width-pad*2,(int)(352*scale));
            int height=(int)(106*scale);
            if(width<240*scale || height+2*pad>work.Height) return Rectangle.Empty;
            int x=Math.Max(work.Left+pad,Math.Min(target.Left,work.Right-width-pad));
            int y=Math.Max(work.Top+pad,Math.Min(target.Top,work.Bottom-height-pad));
            Rectangle[] choices={
                new Rectangle(x,target.Bottom+pad,width,height),
                new Rectangle(x,target.Top-height-pad,width,height),
                new Rectangle(target.Right+pad,y,width,height),
                new Rectangle(target.Left-width-pad,y,width,height)
            };
            foreach(Rectangle r in choices) if(work.Contains(r)&&!target.IntersectsWith(r)) return r;
            return Rectangle.Empty;
        }

        public static void Draw(Graphics g, Rectangle target, Rectangle tip, float scale, Hit hit) {
            g.SmoothingMode=SmoothingMode.AntiAlias;
            Rectangle ring=Rectangle.Inflate(target,3,3);
            Color mint=Color.FromArgb(104,242,217);
            Color ink=Color.FromArgb(18,39,71);
            using(Pen under=new Pen(ink,Math.Max(5,5*scale)))
            using(Pen edge=new Pen(mint,Math.Max(2,2*scale))) {
                g.DrawRectangle(under,ring);
                g.DrawRectangle(edge,ring);
            }
            if(tip.IsEmpty) return;
            using(Brush background=new SolidBrush(ink))
            using(Brush light=new SolidBrush(mint))
            using(Brush fg=new SolidBrush(Color.White))
            using(Font title=new Font("Microsoft YaHei UI",17*scale,FontStyle.Bold,GraphicsUnit.Pixel))
            using(Font text=new Font("Microsoft YaHei UI",15*scale,FontStyle.Regular,GraphicsUnit.Pixel))
            using(StringFormat wrap=new StringFormat()) {
                wrap.Trimming=StringTrimming.EllipsisCharacter;
                float pad=16*scale;
                g.FillRectangle(background,tip);
                g.FillRectangle(light,tip.X,tip.Y,4*scale,tip.Height);
                g.DrawString("Mio   /   "+hit.App+"   ·   "+hit.Label,title,light,
                    new RectangleF(tip.X+pad,tip.Y+10*scale,tip.Width-2*pad,27*scale),wrap);
                g.DrawString(hit.Hint,text,fg,
                    new RectangleF(tip.X+pad,tip.Y+40*scale,tip.Width-2*pad,tip.Height-47*scale),wrap);
            }
        }
    }

    internal sealed class Guide : Form {
        private Hit hit;
        private Rectangle ring,tip;
        private float scale;
        protected override bool ShowWithoutActivation { get {return true;} }
        protected override CreateParams CreateParams {
            get {
                CreateParams p=base.CreateParams;
                // NOACTIVATE | TOOLWINDOW | LAYERED | TRANSPARENT
                p.ExStyle |= 0x08000000 | 0x80 | 0x80000 | 0x20;
                return p;
            }
        }
        public Guide() {
            FormBorderStyle=FormBorderStyle.None;
            AutoScaleMode=AutoScaleMode.None;
            ShowInTaskbar=false;
            StartPosition=FormStartPosition.Manual;
            BackColor=TransparencyKey=Color.Magenta;
            DoubleBuffered=true;
            TopMost=true;
        }
        public void ShowHit(Hit h, Point pointer, float dpi) {
            hit=h;
            scale=dpi;
            Rectangle work=Screen.FromPoint(pointer).WorkingArea;
            // The practice panel has its own status area. Leave its stop button unobstructed.
            tip=h.App=="米欧"?Rectangle.Empty:MioPoint.Layout.Place(work,h.Bounds,scale);
            Rectangle region=Rectangle.Inflate(h.Bounds,12,12);
            if(!tip.IsEmpty) region=Rectangle.Union(region,tip);
            Bounds=region;
            ring=h.Bounds;
            ring.Offset(-region.X,-region.Y);
            if(!tip.IsEmpty) tip.Offset(-region.X,-region.Y);
            Show();
            Invalidate();
        }
        protected override void OnPaint(PaintEventArgs e) {
            base.OnPaint(e);
            if(hit!=null) MioPoint.Layout.Draw(e.Graphics,ring,tip,scale,hit);
        }
        protected override void WndProc(ref Message m) {
            if(m.Msg==0x84) { m.Result=new IntPtr(-1); return; } // HTTRANSPARENT
            base.WndProc(ref m);
        }
    }
}
