; SONIQ portable EXE: unpacks to a temporary folder, runs, and cleans up on exit.
; Nothing is installed. User data stays in AppData, as with the installed app.
#ifndef MyAppVersion
  #define MyAppVersion "1.0.0"
#endif

[Setup]
AppName=SONIQ
AppVersion={#MyAppVersion}
AppPublisher=SONIQ
CreateAppDir=no
Uninstallable=no
PrivilegesRequired=lowest
OutputDir=..\build\windows\installer
OutputBaseFilename=SONIQ-{#MyAppVersion}-windows-portable
Compression=lzma2
SolidCompression=yes
SetupIconFile=runner\resources\app_icon.ico
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
DisableWelcomePage=yes
DisableReadyPage=yes
DisableFinishedPage=yes

[Files]
Source: "..\build\windows\x64\runner\Release\*"; DestDir: "{tmp}\SONIQ"; Flags: recursesubdirs createallsubdirs

[Run]
Filename: "{tmp}\SONIQ\soniq.exe"; WorkingDir: "{tmp}\SONIQ"
