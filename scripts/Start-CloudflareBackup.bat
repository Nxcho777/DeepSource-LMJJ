@echo off
setlocal
pwsh.exe -NoLogo -NoProfile -File "%~dp0Infrastructure.ps1" StartBackup -AuthorizeRemote -FirebaseProjectId deepsource-eft -HostingProjectId project-88cc9b2f-c548-4b0d-b2b -CloudRunEndpointsFile "%~dp0..\build\cloud-run\plan\cloud-run-endpoints.json"
exit /b %errorlevel%
