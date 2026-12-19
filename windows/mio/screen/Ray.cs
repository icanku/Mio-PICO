using System;
using System.Drawing;
using System.Drawing.Drawing2D;
namespace MioPoint {
    internal static class Ray {
        static LinearGradientBrush Tint(Rectangle r,params string[] colors){
            var b=new LinearGradientBrush(r,Color.White,Color.White,74f);
            var ramp=new ColorBlend(colors.Length);
            for(int i=0;i<colors.Length;i++){ramp.Colors[i]=ColorTranslator.FromHtml("#"+colors[i]);ramp.Positions[i]=i/(float)(colors.Length-1);}
            b.InterpolationColors=ramp;
            return b;
        }
        internal static void Draw(Graphics g,double t,Mood mood,float aimX,float aimY,bool freeze){
            var old=g.Save();
            g.ScaleTransform(.67f,.67f);g.TranslateTransform(0,-174);
            float beat=freeze?0:(float)Math.Sin(t*(mood==Mood.Thinking?4.5:1.95));
            using(var edge=new Pen(Color.FromArgb(210,219,255,255),2.6f))
            using(var shadow=new Pen(Color.FromArgb(65,5,30,91),7))
            using(var ink=new Pen(Color.FromArgb(37,42,88),4){StartCap=LineCap.Round,EndCap=LineCap.Round})
            using(var dark=new SolidBrush(ink.Color))
            using(var blush=new SolidBrush(Color.FromArgb(255,165,106)))
            using(var glint=new SolidBrush(Color.FromArgb(155,255,255,255)))
            using(var sheen=new SolidBrush(Color.FromArgb(70,255,255,255)))
            using(var fin=Tint(new Rectangle(0,35,180,229),"d5ffff","5cecd9","81b4ff","cabfff","8fe9ff"))
            using(var face=Tint(new Rectangle(-125,75,250,204),"ffffff","b2dfff","d6dcff","a5aef3","98e1ff"))
            using(var palm=Tint(new Rectangle(0,189,76,60),"faffff","c8efff","8baaff","bdc2ff"))
            using(var gold=Tint(new Rectangle(-50,177,100,77),"fffac0","ffcf61","f7a53b","fffcc0")){
                var tail=g.Save();
                g.TranslateTransform(-11,236);g.RotateTransform(beat*12);g.TranslateTransform(11,-236);
                using(var path=new GraphicsPath()){
                    path.AddBezier(-55,220,-21,360,120,324,74,275);
                    path.AddBezier(74,275,56,257,35,265,31,283);
                    path.AddBezier(31,283,75,260,67,323,26,288);
                    path.AddBezier(26,288,-6,264,11,244,16,220);
                    path.CloseFigure();g.FillPath(fin,path);g.DrawPath(edge,path);
                }
                g.Restore(tail);
                foreach(int d in new[]{1,-1}){
                    var wing=g.Save();g.ScaleTransform(d,1);
                    g.TranslateTransform(79,171);g.RotateTransform(beat*10+(mood==Mood.Listening?-12:mood==Mood.Confirm?10:0));g.TranslateTransform(-79,-171);
                    using(var p=new GraphicsPath()){
                        p.AddBezier(43,118,99,154,162,132,175,93);
                        p.AddBezier(175,93,185,65,156,58,148,80);
                        p.AddBezier(148,80,132,56,164,27,195,49);
                        p.AddBezier(195,49,226,69,223,128,201,170);
                        p.AddBezier(201,170,168,236,86,229,36,266);
                        p.AddLine(36,266,2,204);p.CloseFigure();
                        g.DrawPath(shadow,p);g.FillPath(fin,p);g.DrawPath(edge,p);
                    }
                    using(var p=new GraphicsPath()){
                        p.AddBezier(54,144,127,176,176,143,189,81);
                        p.AddBezier(189,81,215,158,172,214,62,235);
                        g.FillPath(sheen,p);
                    }
                    g.DrawBezier(edge,159,56,190,32,219,83,207,121);
                    g.DrawBezier(edge,81,219,152,204,174,194,195,128);
                    g.FillPolygon(Brushes.White,new Point[]{new Point(146,147),new Point(150,159),new Point(161,162),new Point(150,165),new Point(146,177),new Point(142,165),new Point(131,162),new Point(142,159)});
                    g.FillEllipse(glint,158,145,5,5);g.FillEllipse(glint,135,180,4,4);g.Restore(wing);
                }
                using(var p=new GraphicsPath()){
                    p.AddBezier(0,75,-60,74,-61,126,-131,132);
                    p.AddBezier(-131,132,-110,215,-55,250,0,280);
                    p.AddBezier(0,280,55,250,110,215,131,132);
                    p.AddBezier(131,132,61,126,60,74,0,75);
                    g.FillPath(face,p);g.DrawPath(edge,p);
                }
                g.FillEllipse(sheen,-67,87,133,140);
                g.FillEllipse(glint,-26,91,33,10);
                foreach(int d in new[]{1,-1}){
                    var layer=g.Save();g.ScaleTransform(d,1);
                    using(var pen=new Pen(Color.FromArgb(162,219,255),10))g.DrawBezier(pen,25,99,26,65,41,65,54,64+beat*5);
                    g.FillEllipse(fin,41,55+beat*5,28,19);g.FillEllipse(glint,45,57+beat*5,14,5);
                    float x=48+aimX*d*8,y=153+aimY*6;
                    if(!freeze && t%4.3>4.13)g.DrawBezier(ink,x-13,y+3,x-7,y-10,x+7,y-10,x+13,y+3);
                    else{
                        g.FillEllipse(dark,x-14,y-18,28,36);
                        g.FillEllipse(Brushes.White,x-5*d-5,y-13,10,10);
                        g.FillEllipse(glint,x+4*d-2,y+4,4,4);
                    }
                    g.FillEllipse(blush,65,169,7,7);g.FillEllipse(blush,75,163,6,6);g.FillEllipse(blush,79,172,6,6);
                    g.Restore(layer);
                }
                if(mood==Mood.Speaking&&!freeze)g.FillEllipse(dark,-10,166,20,9+(float)Math.Sin(13*t)*6);
                else g.DrawBezier(ink,-12,169,-5,181,5,181,12,169);
                using(var folder=Pearl.Round(new Rectangle(-50,191,100,63),14)){
                    g.FillRectangle(gold,-47,184,40,15);g.FillPath(gold,folder);g.DrawPath(edge,folder);
                    g.FillRectangle(sheen,-44,199,88,9);
                    if(mood==Mood.Confirm){g.DrawEllipse(ink,-8,207,16,22);g.FillRectangle(dark,-14,218,28,18);}
                }
                foreach(int d in new[]{1,-1}){
                    var hand=g.Save();g.ScaleTransform(d,1);g.TranslateTransform(56,215);g.RotateTransform(-33+beat*5);
                    g.FillEllipse(palm,-30,-18,60,36);g.DrawEllipse(edge,-30,-18,60,36);
                    g.FillEllipse(glint,-8,-12,23,6);g.Restore(hand);
                }
            }
            g.Restore(old);
        }
    }
}
