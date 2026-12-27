# No DEX, permissions or app data. A framework Activity is enough to check a real launch.
param(
    [string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$Output = "$PSScriptRoot\..\..\app\build\visibility-fixtures"
)
$ErrorActionPreference = 'Stop'
$tools = Join-Path $Sdk 'build-tools\36.0.0'
$platform = Join-Path $Sdk 'platforms\android-37.0\android.jar'
$debugKey = Join-Path $env:USERPROFILE '.android\debug.keystore'
if (!(Test-Path -LiteralPath $debugKey)) { throw 'Build the debug application first.' }

foreach ($name in 'visible','details','hidden') {
    $dir = Join-Path $Output $name
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
    $category = switch ($name) {
        'visible' { 'LAUNCHER' }
        'details' { 'INFO' }
        'hidden' { '' }
    }
    $filter = if ($category) {
        "<intent-filter><action android:name=""android.intent.action.MAIN""/><category android:name=""android.intent.category.$category""/></intent-filter>"
    } else { '' }
    $manifest = @"
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.autonion.i2.$name" android:versionCode="1">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="37" />
    <application android:hasCode="false" android:allowBackup="false" android:testOnly="true" android:label="Iota $name">
        <activity android:name="android.app.Activity" android:exported="true">$filter</activity>
    </application>
</manifest>
"@
    Set-Content -LiteralPath "$dir\AndroidManifest.xml" -Value $manifest -Encoding ascii
    & "$tools\aapt2.exe" link -I $platform --manifest "$dir\AndroidManifest.xml" -o "$dir\unsigned.apk"
    if ($LASTEXITCODE) { throw "Failed to package $name" }
    & "$tools\apksigner.bat" sign --ks $debugKey --ks-key-alias androiddebugkey --ks-pass pass:android --out "$Output\$name.apk" "$dir\unsigned.apk"
    if ($LASTEXITCODE) { throw "Failed to sign $name with the Android debug key" }
}
