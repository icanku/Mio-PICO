using System;
using System.Threading;
using System.Threading.Tasks;
using System.Drawing;
using System.Windows.Forms;
using System.Diagnostics;
using System.Net;

namespace MioPoint {
    // The caller owns the bitmap. Only confirmed online analysis uses a temporary PNG.
    internal sealed class Review : Form {
        private readonly Bitmap image;
        private readonly Hit hit;
        private readonly Point point;
        private readonly Button clear=new Button(), cancel=new Button();
        private readonly FlowLayoutPanel buttons=new FlowLayoutPanel();
        private readonly Conversation chat=new Conversation();
        private readonly TextBox output=new TextBox();
        private readonly ComboBox question=new ComboBox();
        private readonly System.Windows.Forms.Timer lifetime=new System.Windows.Forms.Timer();
        private CancellationTokenSource operation;
        private readonly Button share=new Button();
        private string latest;
        internal void Connect(string initial,Action<string> back) {
            if(!String.IsNullOrWhiteSpace(initial) && initial.Length<=300) question.Text=initial;
            var grid=(TableLayoutPanel)Controls[0];
            grid.Controls.Remove(cancel);
            var pair=new TableLayoutPanel{Dock=DockStyle.Fill,ColumnCount=2,RowCount=1};
            pair.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,52));
            pair.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,48));
            share.Text="带回本机对话";share.Enabled=false;share.Dock=DockStyle.Fill;
            share.Click+=delegate {if(latest!=null && operation==null){back(latest);Close();}};
            clear.Click+=delegate {latest=null;share.Enabled=false;};
            pair.Controls.Add(share,0,0);pair.Controls.Add(cancel,1,0);
            grid.Controls.Add(pair,1,3);
        }
        internal Review(Bitmap pixels,Point location,Hit clue,bool example,Rectangle? testArea=null) {
            image=pixels;point=location;hit=clue;
            Text="Mio  1.0    /    "+(example?"练习图 · 未读取桌面":"区域预览 · 尚未分析");
            StartPosition=FormStartPosition.CenterScreen;
            AutoScaleMode=AutoScaleMode.None;
            BackColor=Color.White;
            Font=new Font("Microsoft YaHei UI",16,FontStyle.Regular,GraphicsUnit.Pixel);
            var area=testArea??Screen.FromPoint(Cursor.Position).WorkingArea;
            ClientSize=new Size(Math.Min(950,area.Width-36),Math.Min(604,area.Height-70));
            MinimumSize=new Size(Math.Min(720,area.Width-12),Math.Min(500,area.Height-12));
            var grid=new TableLayoutPanel {Dock=DockStyle.Fill,ColumnCount=2,RowCount=4,Padding=new Padding(15)};
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,57));
            grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,43));
            foreach(int row in new[]{62,0,66,66}) grid.RowStyles.Add(new RowStyle(row==0?SizeType.Percent:SizeType.Absolute,row==0?100:row));
            Controls.Add(grid);
            var header=new Label{Dock=DockStyle.Fill,TextAlign=ContentAlignment.MiddleLeft,ForeColor=Color.FromArgb(20,48,84),
                Text=(example?"固定练习图":"仅本次截取")+"   /   "+image.Width+" × "+image.Height+
                " px     ·     蓝色圆圈标出指向位置，圆圈不会传给模型。"};
            grid.Controls.Add(header,0,0);grid.SetColumnSpan(header,2);
            var preview=new PictureBox{Dock=DockStyle.Fill,SizeMode=PictureBoxSizeMode.Zoom,Image=image,BackColor=Color.FromArgb(230,238,247)};
            preview.Paint+=delegate(object sender,PaintEventArgs e){
                float zoom=Math.Min(preview.ClientSize.Width/(float)image.Width,preview.ClientSize.Height/(float)image.Height);
                float x=(preview.ClientSize.Width-image.Width*zoom)/2+point.X*zoom;
                float y=(preview.ClientSize.Height-image.Height*zoom)/2+point.Y*zoom;
                using(Pen edge=new Pen(Color.White,6)) using(Pen ink=new Pen(Color.RoyalBlue,3)) {
                    e.Graphics.DrawEllipse(edge,x-11,y-11,22,22);
                    e.Graphics.DrawEllipse(ink,x-11,y-11,22,22);
                }
            };
            grid.Controls.Add(preview,0,1);
            output.Multiline=true; output.ReadOnly=true; output.ScrollBars=ScrollBars.Vertical;
            output.Dock=DockStyle.Fill; output.BorderStyle=BorderStyle.None;
            output.BackColor=Color.FromArgb(239,248,246); output.ForeColor=Color.FromArgb(17,59,71);
            output.Text=Clue()+"核对预览，避开密码、私人消息等敏感信息。下方可直接输入问题或选择常用问法。\r\n\r\n本机分析　使用本机 Qwen3-VL。\r\n\r\n问 Codex　再次确认后将这张局部图及问题在线发送，可能消耗额度。";
            grid.Controls.Add(output,1,1);
            question.DropDownStyle=ComboBoxStyle.DropDown;
            question.MaxLength=300;
            question.AccessibleName="输入问题或选择常用问法";
            question.Items.AddRange(new object[]{"这里是什么","这里有什么用","我该怎么做"});
            question.SelectedIndex=1;question.Anchor=AnchorStyles.Left|AnchorStyles.Right;
            grid.Controls.Add(question,0,2);
            buttons.Dock=DockStyle.Fill;buttons.AutoScroll=true;buttons.WrapContents=false;
            buttons.Margin=Padding.Empty;
            foreach(var agent in Agents.All) {
                var button=new Button{Tag=agent,Text=agent==Agents.All[0]?"本机分析":"问 "+agent.Name,
                    AccessibleName=agent.Name+(agent.Cloud?" 在线":" 本机"),FlatStyle=FlatStyle.Flat,
                    BackColor=agent.Cloud?Color.FromArgb(0,111,101):Color.FromArgb(45,75,195),
                    ForeColor=Color.White,Height=52};
                button.Click+=Analyze;buttons.Controls.Add(button);
            }
            buttons.Resize+=delegate {
                foreach(Control b in buttons.Controls) b.Width=Math.Max(110,buttons.ClientSize.Width/buttons.Controls.Count-7);
            };
            grid.Controls.Add(buttons,1,2);
            var footer=new TableLayoutPanel{Dock=DockStyle.Fill,ColumnCount=2,RowCount=1};
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
            footer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute,114));
            if(Probe.Eligible(hit)){
                var press=new Button{Text="按一次「"+hit.Label+"」",Dock=DockStyle.Fill};
                press.Click+=async delegate{
                    if(operation!=null || !Probe.Eligible(hit)){press.Enabled=false;output.Text="已超时，请重新指向。";return;}
                    if(MessageBox.Show(this,"在 Windows 计算器按一次「"+hit.Label+"」？这会改变当前算式。","核对计算器按键",MessageBoxButtons.YesNo,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)!=DialogResult.Yes||IsDisposed||!Visible)return;
                    press.Enabled=buttons.Enabled=clear.Enabled=question.Enabled=share.Enabled=false;
                    latest=null;
                    var job=operation=new CancellationTokenSource(4000);
                    output.Text="正在复核原按键…";
                    var guard=job.Token;var task=Task.Run(()=>Probe.Press(hit,guard));
                    var winner=await Task.WhenAny(task,Task.Delay(4100));
                    job.Cancel();operation=null;job.Dispose();
                    if(IsDisposed||!Visible)return;
                    output.Text=winner==task?task.Result:"等待超时。请核对计算器，勿重复提交。";
                };
                footer.Controls.Add(press,0,0);
            }else footer.Controls.Add(new Label {Dock=DockStyle.Fill,TextAlign=ContentAlignment.MiddleLeft,
                Text="同一张图可追问，各自保留两轮。\r\n两分钟无操作自动关闭。Esc 关闭。"},0,0);
            clear.Text="清空对话";clear.Dock=DockStyle.Fill;
            clear.Click+=delegate {chat.Clear();output.Text=Clue()+"对话已清空，仍使用当前截图。";question.Text="";question.Focus();ResetIdle();};
            footer.Controls.Add(clear,1,0);grid.Controls.Add(footer,0,3);
            cancel.Text="关闭并丢弃";cancel.Dock=DockStyle.Fill;
            cancel.Click+=delegate {Close();}; CancelButton=cancel;
            grid.Controls.Add(cancel,1,3);
            lifetime.Interval=120000;lifetime.Tick+=delegate {Close();};
            Shown+=delegate {cancel.Focus();lifetime.Start();};
            question.TextChanged+=delegate {if(Visible && operation==null)ResetIdle();};
            FormClosed+=delegate {lifetime.Dispose();chat.Clear();if(operation!=null)operation.Cancel();preview.Image=null;};
        }
        internal bool CheckLayout() {
            PerformLayout();buttons.PerformLayout();
            if(buttons.Controls.Count!=Agents.All.Length || !clear.Enabled || !question.Enabled) return false;
            foreach(Control b in buttons.Controls)
                if(!buttons.ClientRectangle.Contains(b.Bounds) || !(b.Tag is Agent)) return false;
            return true;
        }
        private void ResetIdle(){lifetime.Stop();lifetime.Interval=120000;lifetime.Start();}
        private string Clue() {
            return hit==null?"":"控件识别　"+hit.App+" · "+hit.Label+"\r\n"+hit.Hint+"\r\n\r\n";
        }
        private async void Analyze(object sender,EventArgs e) {
            if(operation!=null || !buttons.Enabled) return;
            var agent=(Agent)((Button)sender).Tag;
            bool cloud=agent.Cloud;
            string query=question.Text.Trim();
            if(query.Length==0 || query.Length>300) {question.Focus();return;}
            bool confirmed=false;
            if(cloud) {
                confirmed=MessageBox.Show(this,"将本图、指向位置、控件提示、本次问题以及 "+agent.Name+" 在此图的 "+chat.Count(agent)+" 轮历史问答发送至 "+agent.Name+"。图片会临时写入电脑，可能消耗账号额度。请先核对隐私。\r\n\r\n"+query+"\r\n\r\n是否发送本次请求？",
                    "确认在线发送",MessageBoxButtons.YesNo,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)==DialogResult.Yes;
                if(!confirmed || IsDisposed || !Visible) return;
            }
            string prompt=chat.Prompt(agent,point,image.Size,hit,query);
            byte[] png=Vision.Encode(image);
            latest=null;share.Enabled=false;
            buttons.Enabled=clear.Enabled=question.Enabled=false;
            Text="Mio  /  "+agent.Name+(cloud?" 在线咨询":" 本机分析");
            cancel.Text="停止并丢弃";cancel.Focus();
            output.Text=Clue()+"你　"+query+"\r\n\r\n正在等待 "+agent.Name+"…"+(cloud?"\r\n关闭可停止等待，已发送的内容无法撤回。":"");
            lifetime.Stop();
            var job=new CancellationTokenSource(agent.Timeout);
            operation=job;
            string result;
            bool success=false;
            try {
                result=Vision.ForDisplay(hit,await Task.Run(()=>agent.Ask(png,prompt,confirmed,job.Token)));
                success=true;
            } catch(System.IO.FileNotFoundException) {
                result="未找到 Codex CLI，请检查安装。";
            } catch(WebException ex) {
                if(ex.Response!=null) ex.Response.Close();
                result="本机模型不可用。请检查 Ollama 和 qwen3-vl:4b。原有控件讲解仍可用。";
            } catch(InvalidOperationException ex) {
                result=cloud && ex.Message.StartsWith("Codex")?ex.Message:"未获得有效回答。";
            } catch(Exception) {
                result="没有得到完整可靠的解释。请重新指向更清晰的区域。";
            } finally { Array.Clear(png,0,png.Length); }
            bool expired=job.IsCancellationRequested;
            operation=null;job.Dispose();
            if(IsDisposed || Disposing || !Visible) return;
            if(success && !expired) {
                chat.Remember(agent,query,result);
                latest=agent.Name+" · "+query+"\r\n"+result;share.Enabled=true;
                question.Text="";
            }
            string status=expired?"请求已超时，本轮未记入对话。":success?"":result;
            output.Text=Clue()+(status.Length>0?status+"\r\n\r\n":"")+chat.Transcript(agent);
            output.SelectionStart=0;output.ScrollToCaret();
            cancel.Text="关闭并丢弃";
            buttons.Enabled=clear.Enabled=question.Enabled=true;
            ResetIdle();question.Focus();question.SelectAll();
        }
        internal static int CheckModel() {
            try {
                using(var clip=Vision.Practice())
                using(var timeout=new CancellationTokenSource(45000)) {
                    var watch=Stopwatch.StartNew();
                    string prompt=Vision.Prompt(new Point(101,192),clip.Size,null,"function");
                    string reply=Vision.Analyze(Vision.Encode(clip),prompt,timeout.Token);
                    Console.WriteLine(reply);
                    if(!reply.Contains("生成图表") && !reply.Contains("制图")) throw new Exception("未识别练习图中的目标");
                    Console.WriteLine("PASS local vision / practice button / {0} ms",watch.ElapsedMilliseconds);
                }
                using(var clip=Vision.Practice())
                using(var timeout=new CancellationTokenSource(45000)) {
                    var hit=Probe.Describe("Button","生成图表");
                    hit.App="米欧";
                    Vision.ApplyPracticeHint(hit);
                    var watch=Stopwatch.StartNew();
                    string reply=Vision.Analyze(Vision.Encode(clip),Vision.Prompt(new Point(101,192),clip.Size,hit,"function"),timeout.Token);
                    Console.WriteLine(reply);
                    if(!reply.Contains("练习") && !reply.Contains("演示")) throw new Exception("未解释练习按钮的限制");
                    Console.WriteLine("PASS local vision / simulated UIA clue / {0} ms",watch.ElapsedMilliseconds);
                }
                using(var chart=new Bitmap(600,340))
                using(var graphics=Graphics.FromImage(chart))
                using(var font=new Font("Microsoft YaHei UI",24,FontStyle.Regular,GraphicsUnit.Pixel))
                using(var timeout=new CancellationTokenSource(45000)) {
                    graphics.Clear(Color.White);
                    graphics.DrawString("书店销量   /   册",font,Brushes.DarkSlateBlue,24,16);
                    int[] values={97,126,108,161};
                    for(int i=0;i<4;i++) {
                        int y=75+i*60;
                        graphics.DrawString((i+1)+" 月",font,Brushes.Black,25,y);
                        graphics.FillRectangle(i==3?Brushes.SeaGreen:Brushes.SteelBlue,105,y,2*values[i],32);
                        graphics.DrawString(values[i].ToString(),font,Brushes.Black,445,y);
                    }
                    var watch=Stopwatch.StartNew();
                    string reply=Vision.Analyze(Vision.Encode(chart),Vision.Prompt(new Point(462,268),chart.Size,null,"describe"),timeout.Token);
                    Console.WriteLine(reply);
                    if(!reply.Contains("161") || !(reply.Contains("4")||reply.Contains("四")))
                        throw new Exception("没有同时读出四月和数量，需人工核对");
                    Console.WriteLine("PASS local vision / chart, no UIA label / {0} ms",watch.ElapsedMilliseconds);
                    var chat=new Conversation();
                    var local=Agents.All[0];
                    var pos=new Point(462,268);
                    string first="请只说第四个月的销量，下一轮我会问它与第二个月的差值。";
                    timeout.CancelAfter(local.Timeout);
                    string one=local.Ask(Vision.Encode(chart),chat.Prompt(local,pos,chart.Size,null,first),false,timeout.Token);
                    if(!one.Contains("161")) throw new Exception("第一轮读数错误");
                    chat.Remember(local,first,one);
                    timeout.CancelAfter(local.Timeout);
                    string two=local.Ask(Vision.Encode(chart),chat.Prompt(local,pos,chart.Size,null,"刚才说的两个月相差多少册？"),false,timeout.Token);
                    Console.WriteLine(one+"\n"+two);
                    if(!two.Contains("35")) throw new Exception("追问差值未命中");
                    Console.WriteLine("PASS local follow-up / 161 - 126 = 35");
                }
                return 0;
            }catch(Exception ex) {Console.Error.WriteLine("Vision check: "+ex.Message);return 1;}
        }
    }
}
