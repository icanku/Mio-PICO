using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;
namespace MioPoint {
    internal class Pearl:Button{
        internal static readonly Color Night=Color.FromArgb(4,8,18),Sheet=Color.FromArgb(17,32,51),Mint=Color.FromArgb(111,229,217),Muted=Color.FromArgb(165,188,218);
        internal string Hint="",Glyph="";
        internal string Kind="";
        internal bool Still;
        internal static GraphicsPath Round(Rectangle r,int d){
            var p=new GraphicsPath();p.AddArc(r.Left,r.Top,d,d,180,90);p.AddArc(r.Right-d,r.Top,d,d,270,90);
            p.AddArc(r.Right-d,r.Bottom-d,d,d,0,90);p.AddArc(r.Left,r.Bottom-d,d,d,90,90);p.CloseFigure();return p;
        }
        internal static void Box(Graphics g,Rectangle r,int d,Color fill,Color edge){
            using(var path=Round(r,d))
            using(var b=new SolidBrush(fill))
            using(var p=new Pen(edge)){g.FillPath(b,path);g.DrawPath(p,path);}
        }
        internal static void Caption(Graphics g,string s,Rectangle r,int size,bool bold,Color color,bool center=false){
            using(var font=new Font("Microsoft YaHei UI",size,bold?FontStyle.Bold:FontStyle.Regular,GraphicsUnit.Pixel))
                TextRenderer.DrawText(g,s,font,r,color,TextFormatFlags.VerticalCenter|TextFormatFlags.SingleLine|TextFormatFlags.NoPadding|
                    (center?TextFormatFlags.HorizontalCenter:TextFormatFlags.Left));
        }
        internal Pearl(){DoubleBuffered=true;FlatStyle=FlatStyle.Flat;FlatAppearance.BorderSize=0;Cursor=Cursors.Hand;}
        bool hot;
        protected override void OnMouseEnter(EventArgs e){base.OnMouseEnter(e);hot=true;Invalidate();}
        protected override void OnMouseLeave(EventArgs e){base.OnMouseLeave(e);hot=false;Invalidate();}
        void Icon(Graphics g,int x,int y,Color color){
            var saved=g.Save();g.TranslateTransform(x,y);
            using(var p=new Pen(color,1.65f){StartCap=LineCap.Round,EndCap=LineCap.Round,LineJoin=LineJoin.Round}){
                switch(Glyph){
                    case "windows":
                        g.DrawRectangle(p,1,3,18,14);g.DrawLine(p,10,4,10,16);break;
                    case "note":
                        using(var r=Round(new Rectangle(3,1,14,18),5))g.DrawPath(p,r);
                        g.DrawLine(p,7,7,13,7);g.DrawLine(p,7,11,11,11);break;
                    case "idea":
                        g.DrawArc(p,4,1,12,12,135,270);g.DrawLines(p,new[]{new Point(6,11),new Point(8,15),new Point(12,15),new Point(14,11)});
                        g.DrawLine(p,9,18,11,18);break;
                    case "plus":g.DrawLine(p,4,10,16,10);g.DrawLine(p,10,4,10,16);break;
                    case "gear":
                        g.DrawEllipse(p,4,4,12,12);g.DrawEllipse(p,8,8,4,4);
                        g.TranslateTransform(10,10);p.Width=2.4f;
                        for(int i=0;i<8;i++){g.DrawLine(p,0,6,0,8);g.RotateTransform(45);}break;
                    case "mic":
                        using(var r=Round(new Rectangle(7,1,6,11),6))g.DrawPath(p,r);
                        g.DrawArc(p,3,2,14,13,0,180);g.DrawLine(p,10,15,10,18);break;
                    case "scan":
                        g.TranslateTransform(10,10);
                        for(int i=0;i<4;i++){g.DrawLines(p,new[]{new Point(-8,-4),new Point(-8,-8),new Point(-4,-8)});g.RotateTransform(90);}
                        g.DrawLine(p,-6,0,6,0);break;
                    case "help":
                        g.DrawEllipse(p,2,2,16,16);g.DrawArc(p,7.5f,5.5f,5,5,190,255);g.DrawLine(p,10,11,10,11.5f);g.DrawLine(p,10,14,10,14.2f);break;
                    case "send":
                        p.Width=2.2f;
                        if(Text=="打断"){using(var b=new SolidBrush(color))g.FillRectangle(b,4,4,12,12);}
                        else {g.DrawLine(p,10,3,10,17);g.DrawLines(p,new[]{new Point(3,10),new Point(10,3),new Point(17,10)});}break;
                }
            }
            g.Restore(saved);
        }
        protected override void OnPaint(PaintEventArgs e){
            var g=e.Graphics;Aurora.Under(this,g);g.SmoothingMode=SmoothingMode.AntiAlias;
            bool active=Enabled&&(hot||Focused&&ShowFocusCues||Glyph=="scan"&&BackColor==Mint);
            var edge=active?Color.FromArgb(174,Mint):Color.FromArgb(44,184,224,255);
            var ink=Enabled?Color.FromArgb(235,246,255):Muted;
            if(Kind=="card"){
                int y=active&&!Still?3:7;
                if(active){
                    for(int i=0;i<3;i++)Box(g,new Rectangle(i,y-2+i,Width-1-2*i,Height-6-2*i),36,Color.FromArgb(8,Mint),Color.Transparent);
                }
                var r=new Rectangle(2,y,Width-5,Height-10);
                using(var path=Round(r,32))
                using(var brush=new LinearGradientBrush(r,Color.FromArgb(active?44:23,168,226,255),Color.FromArgb(8,170,195,252),65f))
                using(var pen=new Pen(edge)){g.FillPath(brush,path);g.DrawPath(pen,path);}
                Box(g,new Rectangle(18,y+17,37,37),22,Color.FromArgb(22,Mint),Color.FromArgb(35,Mint));
                Icon(g,26,y+25,Mint);
                Caption(g,Text,new Rectangle(18,y+67,Width-22,25),16,true,ink);
                Caption(g,Hint,new Rectangle(18,y+97,Width-20,22),13,false,Muted);
            }else if(Kind=="send"||Kind=="yes"){
                var r=new Rectangle(2,2,Width-5,Height-5);
                using(var path=Round(r,Kind=="send"?r.Width:30))
                using(var brush=new LinearGradientBrush(r,Enabled?Color.FromArgb(92,225,208):Muted,Enabled?Color.FromArgb(79,168,255):Muted,45)){
                    g.FillPath(brush,path);
                    if(active)g.DrawPath(Pens.White,path);
                }
                if(Kind=="send")Icon(g,Width/2-10,Height/2-10,Night);
                else Caption(g,Text,ClientRectangle,16,true,Night,true);
            }else{
                bool tool=Kind=="tool";
                if(active||!tool)Box(g,new Rectangle(1,1,Width-3,Height-3),Math.Min(Height-3,36),
                    Color.FromArgb(active?30:11,185,230,255),edge);
                if(Glyph=="")Caption(g,Text,ClientRectangle,16,true,ink,true);
                else{
                    int x=(Width-Text.Length*14-26)/2;
                    Icon(g,x,Height/2-10,Enabled&&(active||tool)?Mint:ink);
                    Caption(g,Text,new Rectangle(x+26,0,Width-x-26,Height),14,false,ink);
                }
            }
        }
    }
    internal class Switch:CheckBox{
        internal string Hint="";
        internal Switch(){DoubleBuffered=true;Cursor=Cursors.Hand;AutoSize=false;}
        protected override void OnPaint(PaintEventArgs e){
            var g=e.Graphics;g.Clear(BackColor);g.SmoothingMode=SmoothingMode.AntiAlias;
            Pearl.Caption(g,Text,new Rectangle(0,1,Width-55,24),15,true,Enabled?ForeColor:Pearl.Muted);
            Pearl.Caption(g,Hint,new Rectangle(0,26,Width,20),12,false,Pearl.Muted);
            Pearl.Box(g,new Rectangle(Width-41,10,38,21),20,Checked?Pearl.Mint:Color.FromArgb(60,81,105),Focused&&ShowFocusCues?Color.White:Color.Transparent);
            using(var dot=new SolidBrush(Checked?Pearl.Night:Color.White))g.FillEllipse(dot,Width-(Checked?21:38),13,15,15);
        }
    }
}
