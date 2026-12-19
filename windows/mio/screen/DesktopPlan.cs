using System;
using System.Text;
using System.Text.RegularExpressions;
using System.IO;
using System.Linq;
using System.Drawing;
using System.Diagnostics;
using System.Threading;
using System.Windows.Forms;
using System.Runtime.InteropServices;

namespace MioPoint {
    internal sealed class DesktopPlan {
        internal string Title, Detail, Body, Destination;
        string[] targets;
        string layout;
        internal string App {
            get {
                if(targets!=null && targets.Length==1 && (targets[0]=="计算器"||targets[0]=="记事本"))return targets[0];
                if(layout!=null)return Title.Split(' ')[0];
                return "";
            }
        }
        internal static string Resolve(string q,string app){
            if(app!="计算器"&&app!="记事本")return q;
            return Regex.Replace(q,@"^(?:米欧[，, ]*)?(?:请)?(?:帮我)?(?:再)?(?:把|将)?(它|这个窗口)(?=放|移|靠|贴)",app);
        }
        IntPtr window;
        int pid;
        readonly Stopwatch age=Stopwatch.StartNew();
        int consumed;
        internal int Seconds {get{return Math.Max(0,60-(int)age.Elapsed.TotalSeconds);}}
        internal bool Ready {get{return age.ElapsedMilliseconds>=600 && !Expired;}}
        internal bool Expired {get{return age.Elapsed.TotalSeconds>=60;}}
        internal bool Available {get{return targets!=null || Destination!=null || window!=IntPtr.Zero;}}
        internal void Cancel(){Interlocked.Exchange(ref consumed,1);}
        internal static DesktopPlan Parse(string query,string last) {
            if(String.IsNullOrWhiteSpace(query)||query.Length>300)return null;
            string q=Regex.Replace(query.Trim(),@"^(?:米欧[，, ]*)?(?:请|麻烦)?(?:你)?(?:帮我|给我|替我)?\s*","");
            var note=Regex.Match(q,@"^(?:记一下|记下来|记个笔记|新建笔记|保存笔记)[ ，,：:]*([\s\S]+)$");
            if(note.Success)return Note(note.Groups[1].Value.Trim());
            q=Regex.Replace(q,@"[ 　]","").TrimEnd('。','！','!');
            if(Regex.IsMatch(q,@"^(?:把|将)?(?:刚才|上面|上一条|上次)(?:你)?的?(?:回答|回复)(?:保存为|存为|存成|记成|保存成)笔记$"))
                return String.IsNullOrEmpty(last)?new DesktopPlan{Title="还没有能保存的回答",Detail="先和我聊一句，再让我保存刚才的回答。"}:Note(last);
            if(q=="准备工作环境" || q=="进入工作模式")q="打开记事本和计算器";
            q=q.Replace("，再打开","和").Replace("，然后打开","和").Replace("并且打开","和");
            var launch=Regex.Match(q,@"^(?:打开|启动|运行|开一下|调出)(?:一下)?(记事本|计算器|文档文件夹|图片文件夹|桌面文件夹|文件资源管理器|资源管理器)(?:(?:和|以及|还有|、|，|,|再打开|并打开)(记事本|计算器))?(?:吧|好吗|可以吗)?$");
            if(launch.Success){
                var names=new[]{launch.Groups[1].Value,launch.Groups[2].Value}.Where(n=>n!="").Distinct().ToArray();
                return new DesktopPlan{targets=names,Title="打开"+String.Join("和",names),Detail=String.Join("\r\n",names.Select((s,i)=>(i+1)+"    "+s).ToArray())+"\r\n\r\n只打开应用或文件夹，不读取里面的内容。"};
            }
            q=q.Replace("再把","把");
            if(Regex.IsMatch(q,@"^(?:再)?(?:把|将)?(?:它|这个窗口)(?:放|移|靠|贴).*(?:左|右)"))
                return new DesktopPlan{Title="请选择目标",Detail="你想移动记事本还是计算器？请带上名称再说一次，比如「把记事本放到左边」。"};
            var place=Regex.Match(q,@"^(?:把|将)?(记事本|计算器)(?:窗口)?(?:移到|放在|放到|放|靠|移至|移动到|贴到)(?:屏幕)?(左|右)(?:边|侧|半屏|半边)?$");
            if(place.Success)return Window(place.Groups[1].Value,place.Groups[2].Value);
            var mode=Regex.Match(q,@"^(最大化|还原)(记事本|计算器)(?:窗口)?$");
            if(mode.Success)return Window(mode.Groups[2].Value,mode.Groups[1].Value);
            return null;
        }
        internal static DesktopPlan Note(string text){
            string root=Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            if(String.IsNullOrEmpty(root)||!Path.IsPathRooted(root)||String.IsNullOrWhiteSpace(text))return new DesktopPlan{Title="暂时不能保存",Detail="请检查文档目录和笔记内容。"};
            string file=Path.Combine(root,"Mio Notes","米欧-"+DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+".txt");
            return new DesktopPlan{Title="新建一份笔记",Destination=file,Body=text,Detail=file+"\r\n\r\n"+text};
        }
        [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr handle);
        [DllImport("user32.dll")] static extern bool ShowWindowAsync(IntPtr handle,int command);
        [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr h,IntPtr after,int x,int y,int w,int height,uint flags);
        [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h,out Native.RECT rect);
        [DllImport("user32.dll")] static extern bool IsZoomed(IntPtr h);
        [DllImport("user32.dll")] static extern bool IsIconic(IntPtr h);
        delegate bool Visitor(IntPtr hwnd,IntPtr ignored);
        [DllImport("user32.dll")] static extern bool EnumWindows(Visitor visitor,IntPtr parameter);
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr hwnd,out int id);
        [DllImport("user32.dll")] static extern IntPtr GetWindow(IntPtr hwnd,uint command);
        static DesktopPlan Window(string target,string command) {
            var plan=new DesktopPlan{Title=target+" · "+(command.Length==1?command+"半屏":command),layout=command};
            int found=0;
            var ids=new System.Collections.Generic.HashSet<int>();
            foreach(string name in target=="记事本"?new[]{"notepad"}:new[]{"CalculatorApp","Calculator","Win32Calc"})
                foreach(var process in Process.GetProcessesByName(name))using(process){ids.Add(process.Id);}
            if(ids.Count>0 && !EnumWindows(delegate(IntPtr h,IntPtr unused){
                int id;
                if(GetWindowThreadProcessId(h,out id)!=0 && ids.Contains(id) && IsWindowVisible(h) && GetWindow(h,4)==IntPtr.Zero){
                    plan.pid=id;plan.window=h;found++;
                }
                return true;
            },IntPtr.Zero))found=0;
            if(found!=1){plan.window=IntPtr.Zero;plan.Detail=found==0?"没找到可调整的"+target+"窗口。请先打开它。":"找到多个窗口，请只保留一个可见的"+target+"窗口再试。";}
            else plan.Detail="调整当前找到的"+target+"主窗口（进程 "+plan.pid+"）。\r\n不会输入文字或关闭文件。";
            return plan;
        }
        internal static Rectangle Half(Rectangle r,bool left){
            int first=r.Width/2;
            return new Rectangle(left?r.Left:r.Left+first,r.Top,left?first:r.Width-first,r.Height);
        }
        string Arrange(){
            using(var p=Process.GetProcessById(pid)){
                var fresh=Window(App,layout);
                if(fresh.window!=window || fresh.pid!=pid || p.HasExited || !IsWindowVisible(window))return "目标窗口已变，已取消。";
                var area=Screen.FromHandle(window).WorkingArea;
                if(layout=="最大化"||layout=="还原"){
                    if(!ShowWindowAsync(window,layout=="最大化"?3:9))return "Windows 未接受调整请求。";
                    return "已请求"+Title+"。";
                }
                if(IsIconic(window)||IsZoomed(window)){
                    ShowWindowAsync(window,9);
                    for(int i=0;i<15 && (IsIconic(window)||IsZoomed(window));i++)Thread.Sleep(20);
                    if(IsIconic(window)||IsZoomed(window))return "请先还原目标窗口再试。";
                }
                var r=Half(area,layout=="左");
                Native.RECT final;
                if(!SetWindowPos(window,IntPtr.Zero,r.X,r.Y,r.Width,r.Height,0x4014))return "窗口没有接受调整请求。";
                Thread.Sleep(120);
                return GetWindowRect(window,out final)&&final.Bounds==r?"已调整到"+Title+"。":"已请求调整，请核对位置，应用可能限制尺寸。";
            }
        }
        internal static void WriteNew(string file,string body){
            Directory.CreateDirectory(Path.GetDirectoryName(file));
            using(var f=new FileStream(file,FileMode.CreateNew,FileAccess.Write,FileShare.None))
            using(var output=new StreamWriter(f,new UTF8Encoding(true)))output.Write(body);
        }
        static ProcessStartInfo ProgramFor(string name){
            string path=Environment.SystemDirectory,arg="";
            switch(name){
                case "记事本":path=Path.Combine(path,"notepad.exe");break;
                case "计算器":path=Path.Combine(path,"calc.exe");break;
                default:
                    path=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),"explorer.exe");
                    if(name=="文档文件夹")arg=Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
                    else if(name=="图片文件夹")arg=Environment.GetFolderPath(Environment.SpecialFolder.MyPictures);
                    else if(name=="桌面文件夹")arg=Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
                    else if(name!="资源管理器" && name!="文件资源管理器")throw new InvalidOperationException();
                    if(name.EndsWith("文件夹") && !Directory.Exists(arg))throw new DirectoryNotFoundException();
                    break;
            }
            if(!Path.IsPathRooted(path))throw new InvalidOperationException();
            return new ProcessStartInfo(path,arg==""?"":"\""+arg+"\""){UseShellExecute=false};
        }
        internal static void Check(){
            foreach(var text in new[]{"不要打开记事本","帮我打开记事本.exe","说说如何打开计算器","删掉文档","打开记事本然后执行命令","打开计算器 & echo test","运行 powershell","请打开记事本并保存"})
                if(Parse(text,"")!=null)throw new Exception("unexpected action "+text);
            foreach(var text in new[]{"打开记事本和计算器","米欧，帮我打开记事本，再打开计算器。","准备工作环境"}){
                var demo=Parse(text,"");
                if(demo.targets.Length!=2 || !demo.Available)throw new Exception("two apps");
                foreach(var n in demo.targets){
                    var psi=ProgramFor(n);
                    if(psi.UseShellExecute || !Path.IsPathRooted(psi.FileName) || !File.Exists(psi.FileName) || psi.Arguments!="")throw new Exception("app target");
                }
                demo.Cancel();
                if(!demo.Confirm().Contains("失效"))throw new Exception("cancelled launch");
            }
            if(Parse("把刚才的回答保存为笔记","").Available)throw new Exception("empty response");
            if(Resolve("再把它放到左边","记事本")!="记事本放到左边"||Resolve("把它放到左边","")!="把它放到左边")throw new Exception("follow-up");
            if(Parse("把它放到左边","").Available)throw new Exception("ambiguous target");
            var task=Parse("把刚才的回答保存为笔记","测试笔记");
            if(task.Body!="测试笔记" || Parse("帮我记一下 明天开会","").Body!="明天开会")throw new Exception("note content");
            var root=Path.Combine(Path.GetTempPath(),"MioTest-"+Guid.NewGuid().ToString("N"));
            string path=Path.Combine(root,"note.txt");
            try{
                task.Destination=path;
                if(!task.Confirm().Contains("已保存") || File.ReadAllText(path)!="测试笔记")throw new Exception("save");
                if(!task.Confirm().Contains("失效"))throw new Exception("single use");
                var conflict=Note("不得覆盖");conflict.Destination=path;
                if(conflict.Confirm().Contains("已保存") || File.ReadAllText(path)!="测试笔记")throw new Exception("overwrite");
            }finally{if(File.Exists(path))File.Delete(path);if(Directory.Exists(root))Directory.Delete(root);}
            var area=new Rectangle(-1281,30,1281,680);
            var left=Half(area,true);var right=Half(area,false);
            if(left.Right!=right.Left||Rectangle.Union(left,right)!=area)throw new Exception("layout");
            using(var hidden=new Form{StartPosition=FormStartPosition.Manual,Bounds=new Rectangle(0,0,400,260)}){
                Native.RECT r;
                if(!SetWindowPos(hidden.Handle,IntPtr.Zero,30,30,480,300,0x14)||!GetWindowRect(hidden.Handle,out r)||r.Bounds.Width!=480||hidden.Visible)
                    throw new Exception("hidden window");
            }
            Console.WriteLine("PASS desktop / reject, plan, cancel, fixed exe paths, real temporary TXT, replay, conflict, window geometry and hidden move");
        }
        internal string Confirm(){
            if(Interlocked.Exchange(ref consumed,1)!=0 || Expired || !Available)return "操作已失效，请重新提出。";
            try{
                if(Destination!=null){WriteNew(Destination,Body);return "笔记已保存到\r\n"+Destination;}
                if(window!=IntPtr.Zero)return Arrange();
                return String.Join("\r\n",targets.Select(n=>{try{using(var p=Process.Start(ProgramFor(n))){}return "已请求打开"+n+"。";}catch{return "未能打开"+n+"。";}}).ToArray());
            }catch{return "操作没能完成，请检查目标是否仍然可用。";}
        }
    }
}
