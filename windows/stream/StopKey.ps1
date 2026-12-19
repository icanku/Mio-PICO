$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class MioStopKey {
    [StructLayout(LayoutKind.Sequential)]
    public struct Msg {
        public IntPtr hwnd;
        public uint message;
        public UIntPtr wParam;
        public IntPtr lParam;
        public uint time;
        public int x, y;
        public uint priv;
    }
    [DllImport("user32.dll")] public static extern bool RegisterHotKey(IntPtr hwnd,int id,uint modifiers,uint key);
    [DllImport("user32.dll")] public static extern bool UnregisterHotKey(IntPtr hwnd,int id);
    [DllImport("user32.dll")] public static extern int GetMessage(out Msg m,IntPtr hwnd,uint min,uint max);
}
"@
if (![MioStopKey]::RegisterHotKey([IntPtr]::Zero, 1, 0x4003, 0x7A)) { exit 1 }
try {
    [Console]::WriteLine('READY')
    $message = New-Object MioStopKey+Msg
    while ([MioStopKey]::GetMessage([ref]$message,[IntPtr]::Zero,0,0) -gt 0) {
        if ($message.message -eq 0x312) { [Console]::WriteLine('STOP') }
    }
} finally {
    [void][MioStopKey]::UnregisterHotKey([IntPtr]::Zero, 1)
}

