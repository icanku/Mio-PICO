using System;
using System.Linq;
using System.Text.RegularExpressions;

namespace MioPoint {
    // Only normalized, fully parsed commands. Resolve each window again at its own approval.
    internal sealed class Routine {
        readonly string[] steps;
        int index;
        internal int Remaining { get {return steps.Length-index;} }
        internal string Current {get{return steps[index];}}
        internal string Progress {get{return "第 "+(index+1)+" / "+steps.Length+" 步";}}
        internal string Outline {get{return string.Join("\r\n",steps.Select((s,i)=>(i<index?"已提交  ":i==index?"本次    ":"稍后    ")+s));}}
        internal bool Advance(){return ++index<steps.Length;}
        Routine(params string[] s){steps=s;}
        static readonly string[] skills={"打开记事本","打开计算器","打开文档文件夹","打开图片文件夹","打开桌面文件夹","打开资源管理器","把记事本放到左边","把记事本放到右边","把计算器放到左边","把计算器放到右边","最大化记事本","最大化计算器","还原记事本","还原计算器"};
        static Routine Decode(string raw){
            if(raw==null||raw.Length>1000)return null;
            var data=new System.Web.Script.Serialization.JavaScriptSerializer().Deserialize<System.Collections.Generic.Dictionary<string,object>>(raw);
            if(data==null||data.Count!=1||!data.ContainsKey("steps"))return null;
            var list=data["steps"] as System.Collections.ArrayList;
            if(list==null||list.Count<1||list.Count>4)return null;
            string[] names=list.Cast<object>().Select(x=>x as string).ToArray();
            if(names.Any(x=>!skills.Contains(x))||names.Distinct().Count()!=names.Length)return null;
            return new Routine(names);
        }
        internal static Routine Suggest(string goal,System.Threading.CancellationToken token){
            if(string.IsNullOrWhiteSpace(goal)||goal.Length>300||Regex.IsMatch(goal,"不要|禁止|别|不许|删除|密码|脚本|命令行"))return null;
            var schema=new{type="object",additionalProperties=false,required=new[]{"steps"},properties=new{steps=new{type="array",minItems=0,maxItems=4,items=new{type="string",@enum=skills}}}};
            var body=new System.Web.Script.Serialization.JavaScriptSerializer().Serialize(new{
                model="qwen3-8b:latest",stream=false,think=false,format=schema,options=new{temperature=0,num_predict=320,num_ctx=4096},
                messages=new[]{new{role="system",content="你只将用户的电脑操作目标分成1至4个不重复的动作。可选动作："+string.Join("、",skills)+"。需要左右分屏且应用尚未打开时，先打开第一个再移动它，然后打开第二个再移动它。只用用户需要的动作。无法完整满足、有歧义、否定、文本写作、非电脑操作则返回空数组。不要执行。"},new{role="user",content=goal}}
            });
            return Decode(Vision.Post(body,token));
        }
        internal static Routine Parse(string text) {
            var q=Regex.Replace(text.Trim().TrimEnd('。','！','!'),@"[ 　]","");
            q=Regex.Replace(q,@"^(米欧[，,]?)?(请)?(帮我|给我|替我)?(先)?","");
            if(q.Length>300 || Regex.IsMatch(q,"不要|不用|取消|别|不想|能否|怎么|为什么|记一下|记下来|笔记"))return null;
            if(Regex.IsMatch(q,@"^(?:打开)?记事本和计算器[，,]?(?:并|然后)?(?:左右分屏|左右并排|并排|分屏)$|^(?:进入|开启)?分屏工作模式$"))
                return new Routine("打开记事本","把记事本放到左边","打开计算器","把计算器放到右边");
            var parts=Regex.Split(q,@"[，,、]?(?:接着|然后|再|最后|并且|并)[，,]?|[，,、]");
            if(parts.Length<2||parts.Length>4)return null;
            string app="";
            for(int i=0;i<parts.Length;i++){
                var step=DesktopPlan.Resolve(parts[i],app);
                var launch=Regex.Match(step,@"^(?:打开|启动)(记事本|计算器|文档文件夹|图片文件夹|桌面文件夹|资源管理器)$");
                var move=Regex.Match(step,@"^(?:把|将)?(记事本|计算器)(?:窗口)?(?:移到|放在|放到|放|靠|移至|移动到|贴到)(?:屏幕)?(?:左|右)(?:边|侧|半屏|半边)?$");
                var mode=Regex.Match(step,@"^(?:最大化|还原)(记事本|计算器)$");
                if(launch.Success)app=launch.Groups[1].Value;
                else if(move.Success)app=move.Groups[1].Value;
                else if(mode.Success)app=mode.Groups[1].Value;
                else return null;
                parts[i]=step;
            }
            return new Routine(parts);
        }
        internal static void Test(){
            if(Decode("{\"steps\":[\"打开记事本\"]}")==null)throw new Exception("valid plan");
            foreach(var bad in new[]{"{\"steps\":[\"打开记事本\"],\"confirm\":true}","{\"steps\":[\"删除文档\"]}","{\"steps\":[]}","{\"steps\":[\"打开计算器\",\"打开计算器\"]}"})
                if(Decode(bad)!=null)throw new Exception("invalid plan");
            var r=Parse("米欧，先打开记事本，然后把它放到左边");
            if(r==null || r.Remaining!=2 || !r.Advance() || r.Current!="记事本放到左边" || r.Advance())throw new Exception("step order");
            if(Parse("记事本和计算器左右分屏").Remaining!=4)throw new Exception("goal");
            foreach(var q in new[]{"不要打开记事本，再打开计算器","打开计算器，再删除文档","打开记事本，再执行脚本","打开文档文件夹，再把它放到左边","记一下打开计算器，然后最大化计算器"})
                if(Parse(q)!=null)throw new Exception("unrecognized step");
        }
    }
}
