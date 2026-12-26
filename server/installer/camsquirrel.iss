; The installer for Windows. Built by "gradlew installer", which gives Version and Image.
; It installs for the current user, because the data is in the folder of that user too: no administrator is necessary,
; except for the rule of the firewall.

#define Data "{localappdata}\CamSquirrel"

[Setup]
; Never change it: an update finds the installed version with it.
AppId={{B0B2D3B8-6C1E-4F0B-9E43-2B7E5C1A9D64}
AppName=CamSquirrel
AppVersion={#Version}
AppVerName=CamSquirrel {#Version}
AppPublisher=CamSquirrel
VersionInfoVersion={#Version}
DefaultDirName={localappdata}\Programs\CamSquirrel
DisableProgramGroupPage=yes
DisableDirPage=auto
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
; The first version with curl, which MediaMTX needs to report a recording.
MinVersion=10.0.17134
OutputBaseFilename=CamSquirrel-Setup-{#Version}
SetupIconFile=camsquirrel.ico
UninstallDisplayIcon={app}\CamSquirrel.exe
Compression=lzma2/normal
SolidCompression=yes
LZMANumBlockThreads=4
WizardStyle=modern dynamic
; PrepareToInstall stops it, without a loss of the running recordings.
CloseApplications=no

[Tasks]
Name: autostart; Description: "Start CamSquirrel when I sign in to Windows"
Name: firewall; Description: "Allow phones and other computers in my network to connect (asks for an administrator)"
Name: desktopicon; Description: "Create a shortcut on the desktop"; Flags: unchecked

[InstallDelete]
; An update must not keep the libraries of the old version.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#Image}\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\CamSquirrel"; Filename: "{app}\CamSquirrel.exe"
Name: "{autodesktop}\CamSquirrel"; Filename: "{app}\CamSquirrel.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "CamSquirrel"; ValueData: """{app}\CamSquirrel.exe"" --background"; Tasks: autostart; Flags: uninsdeletevalue
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: none; ValueName: "CamSquirrel"; Tasks: not autostart; Flags: deletevalue

[Run]
; TCP: the page. UDP: the live video. Not "profile=private": Windows often calls the network at home a public one.
Filename: "{sys}\cmd.exe"; Parameters: "/c ""netsh advfirewall firewall delete rule name=""CamSquirrel"" & netsh advfirewall firewall add rule name=""CamSquirrel"" dir=in action=allow profile=any remoteip=localsubnet protocol=TCP localport=5480 program=""{app}\CamSquirrel.exe"" & netsh advfirewall firewall add rule name=""CamSquirrel"" dir=in action=allow profile=any remoteip=localsubnet protocol=UDP localport=8483 program=""{app}\app\mediamtx.exe"""""; Verb: runas; Flags: shellexec runhidden waituntilterminated; Tasks: firewall; StatusMsg: "Allowing connections from your network..."
Filename: "{app}\CamSquirrel.exe"; Description: "Start CamSquirrel"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{app}\CamSquirrel.exe"; Parameters: "--stop"; RunOnceId: "Stop"
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""CamSquirrel"""; Verb: runas; Flags: shellexec runhidden waituntilterminated; Tasks: firewall; RunOnceId: "Firewall"

[Code]
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  ResultCode: Integer;
begin
  Result := '';
  if FileExists(ExpandConstant('{app}\CamSquirrel.exe')) then
    if not Exec(ExpandConstant('{app}\CamSquirrel.exe'), '--stop', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) or (ResultCode <> 0) then
      Result := 'CamSquirrel is still running. Quit it with the icon next to the clock, and try again.';
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  { Never delete the data: it contains the key of the videos on S3. }
  if (CurUninstallStep = usPostUninstall) and not UninstallSilent and DirExists(ExpandConstant('{#Data}')) then
    MsgBox('Your settings, keys and recordings are still in' + #13#10 + ExpandConstant('{#Data}') + #13#10#13#10 +
      'A new installation uses them again. If you delete this folder, the videos on S3 can only be played with your recovery code.', mbInformation, MB_OK);
end;
