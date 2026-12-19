using System;
using System.IO;
using System.Text;
using System.Threading;
using System.Diagnostics;
using System.Drawing;
using System.Web.Script.Serialization;

namespace MioPoint {
    internal static class Online {
        const string Args="exec --ephemeral --no-subagents --ignore-user-config --sandbox read-only --disable apps --disable shell_tool -c web_search=disabled -c model_providers.openai.supports_websockets=false --skip-git-repo-check --output-schema answer.json --image crop.png -";
        static string Run(string dir,string prompt,CancellationToken token) {
            token.ThrowIfCancellationRequested();
            string exe=Environment.GetEnvironmentVariable("MIO_CODEX_CLI");
            if(String.IsNullOrEmpty(exe) || !Path.IsPathRooted(exe) || !File.Exists(exe))
                throw new FileNotFoundException("未找到 Codex CLI，请安装或更新 Codex。");
            var psi=new ProcessStartInfo(exe,prompt==null?"login status":Args) {
                UseShellExecute=false,WorkingDirectory=dir,CreateNoWindow=true,
                RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true,
                StandardOutputEncoding=Encoding.UTF8
            };
            using(var proc=Process.Start(psi))
            using(token.Register(delegate {try{if(!proc.HasExited)proc.Kill();}catch(InvalidOperationException){}})) {
                var output=proc.StandardOutput.ReadToEndAsync();
                var errors=proc.StandardError.ReadToEndAsync();
                try {
                    if(prompt!=null) {
                        byte[] bytes=Encoding.UTF8.GetBytes(prompt);
                        proc.StandardInput.BaseStream.Write(bytes,0,bytes.Length);
                    }
                    proc.StandardInput.Close();
                    proc.WaitForExit();
                    token.ThrowIfCancellationRequested();
                    errors.Wait();
                    if(proc.ExitCode!=0) throw new InvalidOperationException(prompt==null?
                        "Codex 尚未登录，请运行 LoginCodex.cmd 后重试。未发送图片。":
                        "Codex 请求失败，请检查网络、账号额度和 CLI 版本。");
                    return output.Result;
                } finally {if(!proc.HasExited)proc.Kill();}
            }
        }
        internal static string Request(byte[] png,string prompt,CancellationToken token) {
            var root=Environment.CurrentDirectory;
            Run(root,null,token);
            token.ThrowIfCancellationRequested();
            var dir=Path.Combine(root,"ask-"+Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(dir);
            string image=Path.Combine(dir,"crop.png"),schema=Path.Combine(dir,"answer.json");
            try {
                File.WriteAllText(schema,new JavaScriptSerializer().Serialize(Vision.Schema()),new UTF8Encoding(false));
                File.WriteAllBytes(image,png);
                return Run(dir,prompt,token);
            } finally {
                File.Delete(image);
                File.Delete(schema);
                if(Directory.GetFileSystemEntries(dir).Length==0) Directory.Delete(dir);
            }
        }
        internal static int Check() {
            try {
                using(var clip=Vision.Practice())
                using(var timeout=new CancellationTokenSource(180000)) {
                    string prompt=Vision.Prompt(new Point(101,192),clip.Size,null,"function");
                    string answer=Vision.ParseAnswer(Request(Vision.Encode(clip),prompt,timeout.Token));
                    Console.WriteLine(answer);
                    return answer.Contains("生成图表") || answer.Contains("制图") ? 0:1;
                }
            } catch(Exception e) {Console.Error.WriteLine(e.Message);return 1;}
        }
    }
}
