using System;
using System.Drawing;

namespace MioPoint {
    // No live window, UI Automation query, input or hotkey registration during checks.
    internal static class Checks {
        private static int passed;
        private static void Check(bool ok,string name) {
            if(!ok) throw new InvalidOperationException(name);
            passed++;
        }
        internal static int Run() {
            try {
                Check(Probe.AppName("msedge")!=null && Probe.AppName("notepad")!=null,"support");
                Check(Probe.AppName("other")==null,"irrelevant process");
                Hit hit=Probe.Describe("Button","生成图表");
                Check(hit!=null && hit.Label=="生成图表","practice control");
                Check(Probe.Describe("Edit","生成图表")==null,"edit");
                Check(Probe.Describe("Text","已选中")==null,"document");
                Hit h=Probe.Describe("Button","personal text");
                Check(h!=null && h.Label=="按钮" && !h.Hint.Contains("personal"),"unknown button");
                foreach(string type in new[]{"Hyperlink","TabItem","MenuItem","CheckBox","RadioButton"}) {
                    Hit other=Probe.Describe(type,@"D:\private\doc.txt");
                    Check(other==null || !(other.Hint+other.Label+other.Kind).Contains("private"),"private "+type);
                }
                var view=new Rectangle(-1600,10,1536,860);
                var p=new Point(-1550,75);
                Check(!Probe.Clip(p,view,-1575,60,100,42).IsEmpty,"negative origin");
                Check(Probe.Clip(p,view,-1575,60,double.NaN,42).IsEmpty,"invalid dimensions");
                Check(Probe.Clip(p,view,-800,60,100,42).IsEmpty,"miss");
                Check(Probe.Clip(p,view,-1600,10,1536,860).IsEmpty,"whole window");
                Check(Probe.Clip(p,view,-1575,60,0,42).IsEmpty,"empty control");
                var partly=Probe.Clip(p,view,-1620,60,140,42);
                Check(!partly.IsEmpty && view.Contains(partly),"partially visible");
                var s=new Session();
                var win=new IntPtr(101);
                var next=new IntPtr(102);
                hit.App="Mio";hit.Bounds=new Rectangle(-1575,60,100,42);hit.Window=win;
                Check(!s.Active && !s.Valid(0,IntPtr.Zero,0),"opt-in");
                s.Begin(win,100,true);
                var token=s.Epoch;
                Check(s.Current(token,win,110,p,hit),"initial");
                Check(!s.Current(token,next,110,p,hit),"foreground changed");
                Check(!s.Current(token,win,110,new Point(-1300,75),hit),"pointer left control");
                Check(!s.Current(token,win,30100,p,hit),"session expired");
                Check(!s.Current(token,win,110,p,null),"unsupported");
                hit.Window=next;
                Check(!s.Current(token,win,110,p,hit),"wrong origin");
                hit.Window=win;
                s.End();
                Check(!s.Current(token,win,120,p,hit),"cancelled");
                s.Begin(win,130,false);
                Check(!s.Current(token,win,140,p,hit),"late after restart");
                Check(!s.Current(s.Epoch,win,6630,p,hit),"single deadline");
                foreach(float scale in new[]{1f,1.25f,1.5f,2f}) {
                    foreach(int x in new[]{view.Left,view.Right-130})
                    foreach(int y in new[]{view.Top,view.Bottom-48}) {
                        var target=new Rectangle(x,y,130,48);
                        var card=Layout.Place(view,target,scale);
                        Check(!card.IsEmpty && view.Contains(card) && !target.IntersectsWith(card),"tip near edge");
                    }
                }
                Check(Layout.Place(new Rectangle(0,0,200,120),new Rectangle(0,0,100,40),1).IsEmpty,"small viewport");
                using(var bitmap=new Bitmap(820,460))
                using(var g=Graphics.FromImage(bitmap)) {
                    Rectangle sample=new Rectangle(50,48,160,55);
                    Rectangle tip=Layout.Place(new Rectangle(0,0,820,460),sample,1.5f);
                    g.Clear(Color.Magenta);
                    Layout.Draw(g,sample,tip,1.5f,hit);
                    Check(bitmap.GetPixel(60,60).ToArgb()==Color.Magenta.ToArgb(),"transparent control center");
                    Check(bitmap.GetPixel(47,65).ToArgb()!=Color.Magenta.ToArgb(),"ring painted");
                    Check(bitmap.GetPixel(tip.X+1,tip.Y+5).ToArgb()!=Color.Magenta.ToArgb(),"tip painted");
                }
                // Only render our own hidden form in memory. No Show(), no hotkeys and no UIA provider.
                using(var panel=new Panel())
                using(var image=new Bitmap(panel.ClientSize.Width,panel.ClientSize.Height)) {
                    Check(!panel.Visible,"hidden panel");
                    hit.App="米欧";
                    panel.DescribeHit(hit);
                    using(Graphics gfx=Graphics.FromImage(image)) gfx.Clear(panel.BackColor);
                    int count=0;
                    Rectangle practice=Rectangle.Empty;
                    var controls=new System.Windows.Forms.Control[panel.Controls.Count];
                    panel.Controls.CopyTo(controls,0);
                    for(int index=controls.Length-1;index>=0;index--) {
                        var control=controls[index];
                        control.DrawToBitmap(image,control.Bounds);
                        if(control is System.Windows.Forms.Button) {
                            count++;
                            Check(panel.ClientRectangle.Contains(control.Bounds),"button in client bounds");
                            if(control.Text=="生成图表") practice=control.Bounds;
                        }
                    }
                    Check(count==5,"practice, arm, stop, capture, sample");
                    Check(image.GetPixel(4,4).ToArgb()==Color.FromArgb(19,41,74).ToArgb(),"panel title rendered");
                    Check(!practice.IsEmpty,"practice bounds");
                    float zoom=panel.ClientSize.Width/544f;
                    Rectangle tip=Layout.Place(panel.ClientRectangle,practice,zoom);
                    Check(!tip.IsEmpty && !tip.IntersectsWith(practice),"practice card");
                    using(Graphics gfx=Graphics.FromImage(image)) Layout.Draw(gfx,practice,Rectangle.Empty,zoom,hit);
                }
                var bounds=new Rectangle(-900,-10,800,640);
                Check(Vision.Crop(new Point(-850,15),bounds,bounds)==new Rectangle(-900,-10,640,384),"top left crop");
                Check(Vision.Crop(new Point(-102,627),bounds,bounds)==new Rectangle(-740,246,640,384),"bottom right crop");
                Check(Vision.Crop(Point.Empty,bounds,bounds).IsEmpty,"outside target");
                Check(Vision.Map(1,1,bounds)==new Point(-101,629),"last pixel");
                Check(Vision.Query("解释这里")=="describe" && Vision.Query("确认保存")==null,"voice intent");
                Check(Vision.Query("这里有什么用？")=="function" && Vision.Query("下一步呢")=="suggest","voice choices");
                bool rejected=false;
                try{Vision.Map(double.NaN,0,bounds);}catch(ArgumentException){rejected=true;}
                Check(rejected,"invalid coordinates");
                using(var clip=Vision.Practice()) Check(clip.Size==new Size(544,384),"practice crop");
                var json=new System.Web.Script.Serialization.JavaScriptSerializer();
                var request=json.Serialize(new {requestId="sample-07",source="pico",intent="function",point=new {x=1,y=0.5}});
                var mapped=Vision.ReadRequest(request,bounds);
                Check(mapped.Id=="sample-07" && mapped.Source=="pico" && mapped.Intent=="function" &&
                    mapped.Location==new Point(-101,310),"offline request");
                foreach(var invalid in new[]{request.Replace("function","save"),request.Replace("pico","app"),
                    request.Replace("0.5","true"),request.Insert(1,"\"confirm\":true,")}) {
                    rejected=false;
                    try{Vision.ReadRequest(invalid,bounds);}catch(System.IO.InvalidDataException){rejected=true;}
                    Check(rejected,"invalid offline request");
                }
                string answer=json.Serialize(new {content="控件",purpose="练习",suggestion="点一下",uncertain=true});
                Func<string,string> wrap=body=>json.Serialize(new {done=true,done_reason="stop",message=new {role="assistant",content=body}});
                string safe=Vision.Parse(wrap(answer));
                Check(Vision.ParseAnswer(answer)==safe,"Codex and Ollama answer parity");
                bool extra=false;
                try{Vision.ParseAnswer(answer.Insert(1,"\"execute\":true,"));}catch(System.IO.InvalidDataException){extra=true;}
                Check(extra,"reject execution in Codex response");
                Check(Vision.ParseAnswer(answer.Replace("true","false")).Contains("点一下"),"Codex normal suggestion");
                Check(safe.Contains("信息不足") && !safe.Contains("点一下"),"uncertainty fallback");
                string wrong=Vision.Parse(wrap(answer.Replace("true","false")));
                Check(!Vision.ForDisplay(hit,wrong).Contains("点一下") && Vision.ForDisplay(hit,wrong).Contains("无需点击"),"practice advice");
                Check(Vision.ForDisplay(hit,safe)==safe && Vision.ForDisplay(null,wrong)==wrong,"preserve uncertainty and unrelated controls");
                foreach(var invalid in new[]{wrap(answer.Insert(1,"\"action\":\"save\",")),wrap(answer).Replace("stop","length")}) {
                    rejected=false;
                    try{Vision.Parse(invalid);}catch(System.IO.InvalidDataException){rejected=true;}
                    Check(rejected,"unsafe or partial answer");
                }
                var chat=new Conversation();
                var local=Agents.All[0];
                int calls=0;
                var remote=new Agent("Test",true,1000,delegate {calls++;return answer;});
                var none=System.Threading.CancellationToken.None;
                rejected=false;
                try{remote.Ask(new byte[0],"test",false,none);}catch(UnauthorizedAccessException){rejected=true;}
                Check(rejected && calls==0,"online consent required");
                Check(remote.Ask(new byte[0],"test",true,none)==safe && calls==1,"confirmed adapter");
                rejected=false;
                try{remote.Ask(new byte[0],"test",false,none);}catch(UnauthorizedAccessException){rejected=true;}
                Check(rejected && calls==1,"no persistent online consent");
                using(var stop=new System.Threading.CancellationTokenSource()){
                    stop.Cancel();rejected=false;
                    try{remote.Ask(new byte[0],"test",true,stop.Token);}catch(OperationCanceledException){rejected=true;}
                    Check(rejected && calls==1,"cancel before dispatch");
                }
                var size=new Size(320,240);
                chat.Remember(local,"private-one","private-answer");
                Check(!chat.Prompt(remote,Point.Empty,size,null,"next").Contains("private"),"local-to-cloud isolation");
                chat.Remember(remote,"remote-one","remote-answer");
                chat.Remember(local,"private-two","second");
                chat.Remember(local,"private-three","third");
                var follow=chat.Prompt(local,Point.Empty,size,null,"next");
                Check(!follow.Contains("private-one") && !follow.Contains("remote-answer"),"age and source separation");
                Check(follow.Contains("second") && follow.Contains("third") && follow.Contains("next"),"history in prompt");
                Check(chat.Count(local)==2 && chat.Count(remote)==1,"per agent count");
                Check(new Conversation().Count(remote)==0,"per image isolation");
                chat.Clear();
                Check(chat.Count(local)==0 && chat.Count(remote)==0,"clear history");
                using(var clip=Vision.Practice())
                foreach(int width in new[]{800,1280})
                using(var review=new Review(clip,new Point(101,192),null,true,new Rectangle(0,0,width,720))) {
                    Check(!review.Visible && review.CheckLayout(),"hidden review layout "+width);
                }
                Check(Probe.Key("num2Button")=="2" && Probe.Key("plusButton")=="加","calc allowlist");
                Check(Probe.Key("clearButton")==null && Probe.Key("saveButton")==null && Probe.Key("numXButton")==null,"deny other actions");
                Hit key=new Hit{Pid=10,Window=new IntPtr(100),Runtime=new[]{1,2},App="计算器",Kind="按钮",Label="2",KeyId="num2Button"};
                Check(Probe.Eligible(key),"live calculator candidate");
                key.Used=1;Check(!Probe.Eligible(key),"reject duplicate");
                key.Used=0;key.App="浏览器";Check(!Probe.Eligible(key),"other app");
                Console.WriteLine("PASS MioPoint / {0} synthetic checks. No desktop observation or input.",passed);
                return 0;
            } catch(Exception e) {
                Console.Error.WriteLine("Failed: "+e.Message);
                return 1;
            }
        }
    }
}
