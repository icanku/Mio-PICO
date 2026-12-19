using System;
using System.Diagnostics;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Text;

public static class MioBrowserTabs {
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetClassName(IntPtr window, StringBuilder name, int length);
    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr window, out uint pid);
    [DllImport("user32.dll")] private static extern short GetAsyncKeyState(int key);
    [DllImport("user32.dll")]
    private static extern uint SendInput(uint count, INPUT[] events, int size);

    [StructLayout(LayoutKind.Sequential)]
    struct Keyboard {
        public ushort key, scan;
        public uint flags, time;
        public UIntPtr extra;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct Mouse {
        public int x, y;
        public uint data, flags, time;
        public UIntPtr extra;
    }
    [StructLayout(LayoutKind.Explicit)]
    struct Data {
        [FieldOffset(0)] public Keyboard keyboard;
        [FieldOffset(0)] public Mouse mouse;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct INPUT {
        public uint type;
        public Data data;
    }

    const ushort Tab = 9, Shift = 16, Ctrl = 17;
    static INPUT Key(ushort key, bool release) {
        var e = new INPUT();
        e.type = 1;
        e.data.keyboard.key = key;
        e.data.keyboard.flags = release ? 2U : 0U;
        return e;
    }
    static INPUT[] Shortcut(int op) {
        if (op == 14) return new [] { Key(Ctrl,false), Key(Shift,false), Key(Tab,false),
                                      Key(Tab,true), Key(Shift,true), Key(Ctrl,true) };
        if (op == 15) return new [] { Key(Ctrl,false), Key(Tab,false), Key(Tab,true), Key(Ctrl,true) };
        return null;
    }
    static bool Matches(string process, string cls) {
        switch (process.ToLowerInvariant()) {
            case "chrome":
            case "msedge":
                return cls == "Chrome_WidgetWin_1";
            case "firefox":
                return cls == "MozillaWindowClass";
            default:
                return false;
        }
    }
    static bool Browser(IntPtr window) {
        if (window == IntPtr.Zero || !IsWindowVisible(window)) return false;
        var cls = new StringBuilder(256);
        uint pid;
        if (GetClassName(window,cls,cls.Capacity) == 0 ||
            GetWindowThreadProcessId(window,out pid) == 0 || pid == 0) return false;
        using (var process = Process.GetProcessById(checked((int)pid)))
            return Matches(process.ProcessName,cls.ToString()) && !process.HasExited;
    }
    static int Parse(string line, long now) {
        long sent;
        if (line == null || line.Length != 16 || line[2] != ' ' ||
            !Int64.TryParse(line.Substring(3),NumberStyles.None,CultureInfo.InvariantCulture,out sent) ||
            sent > now || now - sent > 250) return 0;
        return line.StartsWith("14 ",StringComparison.Ordinal) ? 14 :
               line.StartsWith("15 ",StringComparison.Ordinal) ? 15 : 0;
    }
    static long Now() {
        return (DateTime.UtcNow.Ticks - 621355968000000000L) / TimeSpan.TicksPerMillisecond;
    }
    public static void Handle(string line) {
        int op = Parse(line,Now());
        if (op == 0) return;
        IntPtr window = GetForegroundWindow();
        if (!Browser(window)) return;
        INPUT[] events = Shortcut(op);
        int size = Marshal.SizeOf(typeof(INPUT));
        // Never combine with a physical Ctrl, Shift, Alt, Windows key, Tab or held mouse button.
        foreach (int key in new [] { 1, 2, 4, 9, 16, 17, 18, 91, 92 })
            if (GetAsyncKeyState(key) < 0) return;
        if (Parse(line,Now()) != op || GetForegroundWindow() != window) return;
        // Keep every key-down and key-up for this chord in one OS call.
        uint count = SendInput((uint)events.Length,events,size);
        if (count > 0 && count < events.Length) {
            // Release only keys the partial batch left down.
            for (int i = (int)Math.Min(count, (uint)events.Length-count)-1; i >= 0; --i)
                SendInput(1,new [] { Key(events[i].data.keyboard.key,true) },size);
        }
    }
    public static void SelfTest() {
        // Pure validation only. No queries against the active desktop or calls to SendInput.
        long now = 1800000000000L;
        if (!Matches("chrome","Chrome_WidgetWin_1") || !Matches("MSEdge","Chrome_WidgetWin_1") ||
            !Matches("firefox","MozillaWindowClass") || Matches("msedgewebview2","Chrome_WidgetWin_1") ||
            Matches("firefox","Chrome_WidgetWin_1") || Matches("chrome","#32770") ||
            Matches("notepad","Notepad") || Parse("14 1800000000000",now)!=14 ||
            Parse("15 1799999999800",now)!=15 || Parse("15 1799999999749",now)!=0 ||
            Parse("15 1800000000001",now)!=0 || Parse("16 1800000000000",now)!=0 ||
            Parse("14 1800000000000x",now)!=0 || Shortcut(16)!=null ||
            Marshal.SizeOf(typeof(INPUT)) != (IntPtr.Size == 8 ? 40 : 28))
            throw new Exception("Browser gate check failed");
        foreach (int op in new [] { 14,15 }) {
            var events = Shortcut(op);
            ushort[] expected = op == 14 ? new [] { Ctrl,Shift,Tab } : new [] { Ctrl,Tab };
            if (events.Length != expected.Length*2) throw new Exception("Wrong length");
            for(int i=0;i<expected.Length;i++) {
                var down=events[i].data.keyboard;
                var up=events[events.Length-i-1].data.keyboard;
                if(down.key!=expected[i] || up.key!=expected[i] || down.flags!=0 || up.flags!=2)
                    throw new Exception("Wrong shortcut");
            }
        }
    }
    // The desktop assistant writes only a fixed operation number and timestamp
    // to its private input pipe. Exit at EOF, including when the parent crashes.
    public static int Main(string[] args) {
        if (args.Length == 1 && args[0] == "--self-test") {
            SelfTest();
            Console.WriteLine("PASS browser allowlist / window class / expiry / fixed shortcuts / INPUT layout");
            return 0;
        }
        if (args.Length != 0 || !Console.IsInputRedirected) return 1;
        Console.WriteLine("READY");
        string line;
        while ((line = Console.ReadLine()) != null) {
            try { Handle(line); }
            catch (Exception) { /* A window may have disappeared. Skip the action. */ }
            Console.WriteLine("READY");
        }
        return 0;
    }
}
