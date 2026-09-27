param([string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk",
      [string]$Jdk = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
function Run([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE" }
}
$taskRoot = $PSScriptRoot
$buildRoot = Join-Path $taskRoot 'build'
# One native PowerShell cleanup, constrained to this project's generated build folder.
if (Test-Path -LiteralPath $buildRoot) {
    $resolved = (Resolve-Path -LiteralPath $buildRoot).Path
    if ($resolved -ne [IO.Path]::GetFullPath((Join-Path $taskRoot 'build'))) { throw 'Unexpected build directory' }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
New-Item -ItemType Directory -Force $buildRoot,"$buildRoot\stubs","$buildRoot\classes","$buildRoot\dex","$buildRoot\tests","$buildRoot\res","$buildRoot\gen","$buildRoot\tools" | Out-Null
$bt = Join-Path $Sdk 'build-tools\34.0.0'
$android = Join-Path $Sdk 'platforms\android-28\android.jar'
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"
Copy-Item -Path "$taskRoot\res\*" -Destination "$buildRoot\res" -Recurse
Run "$Jdk\bin\javac.exe" @('-encoding','UTF-8','-d',"$buildRoot\tools","$taskRoot\tools\RenderPreview.java")
Run "$Jdk\bin\java.exe" @('-Djava.awt.headless=true','-cp',"$buildRoot\tools",'RenderPreview',"$buildRoot\res")
Run "$bt\aapt2.exe" @('compile','--dir',"$buildRoot\res",'-o',"$buildRoot\res.zip")
Run "$bt\aapt2.exe" @('link','-o',"$buildRoot\base.apk",'-I',$android,'--manifest',"$taskRoot\AndroidManifest.xml",'--java',"$buildRoot\gen","$buildRoot\res.zip")
$stubs = @((Get-ChildItem "$taskRoot\..\drive-card\stubs" -Recurse -Filter '*.java').FullName)
Run "$Jdk\bin\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-classpath',$android,'-d',"$buildRoot\stubs") + $stubs)
Run "$Jdk\bin\jar.exe" @('cf',"$buildRoot\stubs.jar",'-C',"$buildRoot\stubs",'.')
$sources = @((Get-ChildItem "$taskRoot\src","$buildRoot\gen" -Recurse -Filter '*.java').FullName)
Run "$Jdk\bin\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-classpath',"$android;$buildRoot\stubs.jar",'-d',"$buildRoot\classes") + $sources)
Run "$Jdk\bin\javac.exe" @('-encoding','UTF-8','-d',"$buildRoot\tests","$taskRoot\src\com\coolray\rpm\RpmReading.java","$taskRoot\tests\RpmReadingTest.java")
Run "$Jdk\bin\java.exe" @('-cp',"$buildRoot\tests",'com.coolray.rpm.RpmReadingTest')
$classes = @((Get-ChildItem "$buildRoot\classes" -Recurse -Filter '*.class').FullName)
Run "$bt\d8.bat" (@('--min-api','28','--lib',$android,'--classpath',"$buildRoot\stubs.jar",'--output',"$buildRoot\dex") + $classes)
Run "$Jdk\bin\jar.exe" @('ufM',"$buildRoot\base.apk",'-C',"$buildRoot\dex",'classes.dex')
Run "$bt\zipalign.exe" @('-f','4',"$buildRoot\base.apk","$buildRoot\aligned.apk")
Run "$bt\apksigner.bat" @('sign','--ks',"$env:USERPROFILE\.android\debug.keystore",'--ks-pass','pass:android','--ks-key-alias','androiddebugkey','--key-pass','pass:android','--out',"$buildRoot\coolray-rpm.apk","$buildRoot\aligned.apk")
Run "$bt\apksigner.bat" @('verify',"$buildRoot\coolray-rpm.apk")
Write-Host "Built $buildRoot\coolray-rpm.apk"
