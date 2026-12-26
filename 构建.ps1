$ErrorActionPreference='Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
$w=(Resolve-Path '../work').Path
$env:TMP=$env:TEMP=$env:TMPDIR=$w
$env:ANDROID_USER_HOME=$w
$env:JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=../work -Duser.home=../work -XX:-UsePerfData"
$jdk=(Get-ChildItem "$w/java/*/bin/javac.exe" | Select-Object -First 1).DirectoryName
$bt="$w/tools/android-15"
$api="../work/plat/android-35/android.jar"
if(!$api){throw 'Missing platform android.jar'}
function Invoke-Compiler([string]$exe) {
    & $exe @args
    if ($LASTEXITCODE -ne 0){throw "$exe failed"}
}
$b=Join-Path $w ('out-'+[DateTime]::Now.ToString('MMddHHmmssfff'))
New-Item -ItemType Directory -Path "$b/classes","$b/dex" | Out-Null
Invoke-Compiler "$bt/aapt2.exe" compile --dir res -o "$b/res.zip"
Invoke-Compiler "$bt/aapt2.exe" link -o "$b/app.apk" --manifest AndroidManifest.xml -I "$api" "$b/res.zip"
Invoke-Compiler "$jdk/javac.exe" --release 8 -encoding UTF-8 -classpath "$api" -d "$b/classes" src/MainActivity.java src/DeepSeek.java src/LocalEngine.java src/Device.java src/ReaderService.java
Invoke-Compiler "$jdk/jar.exe" cf "$b/classes.jar" -C "$b/classes" .
Invoke-Compiler "$jdk/java.exe" -cp "$bt/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$api" --output "$b/dex" "$b/classes.jar"
& ./native/build.ps1
$zip=[IO.Compression.ZipFile]::Open("$b/app.apk",'Update')
try{
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$b/dex/classes.dex","classes.dex") | Out-Null
    $runtime="$w/arm/llama-b13683"
    $libs=@('llama-completion','libllama-completion-impl.so','libllama-common.so','libllama.so','libggml.so','libggml-base.so')+@(Get-ChildItem "$runtime/libggml-cpu-*.so" | ForEach-Object Name)
    foreach($lib in $libs){
        $name=if($lib -eq 'llama-completion'){'libxingjian.so'}else{$lib}
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$runtime/$lib","lib/arm64-v8a/$name")|Out-Null
    }
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$runtime/LICENSE","assets/llama-LICENSE.txt")|Out-Null
    $snap="$w/snap/llama-b13683"
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$w/libreader.so","lib/arm64-v8a/libreader.so")|Out-Null
    foreach($so in Get-ChildItem "$snap/lib/*.so"){
        if($so.Name -notmatch '^lib(ggml-(hexagon|opencl|htp-v[0-9]+)|adreno-opencl-kernels)\.so$'){continue}
        $dest=$so.Name.Replace('libggml-hexagon','libxjhexagon').Replace('libggml-opencl','libxjopencl')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$so.FullName,"lib/arm64-v8a/$dest")|Out-Null
    }
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$snap/lib/LICENSE-adreno-opencl-kernels.txt","assets/LICENSE-adreno.txt")|Out-Null
    # Always use Android asset paths, including for nested images on Windows.
    foreach($file in Get-ChildItem -LiteralPath assets -File -Recurse){
        $path=$file.FullName.Substring($PSScriptRoot.Length+1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$file.FullName,$path) | Out-Null
    }
}finally{$zip.Dispose()}
Invoke-Compiler "$bt/zipalign.exe" -f 4 "$b/app.apk" "$b/aligned.apk"
Invoke-Compiler node.exe merge.cjs "$b/aligned.apk" "$w/modelparts.zip" "$b/merged.apk"
$key="$w/private.p12"
$pass="$w/signing.txt"
if(!(Test-Path $key)){
  if(!(Test-Path $pass)){[IO.File]::WriteAllText($pass,[Guid]::NewGuid().ToString("N"))}
  Invoke-Compiler "$jdk/keytool.exe" -genkeypair -keystore $key -storetype PKCS12 '-storepass:file' $pass -alias xingjian -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Xingjian Offline"
}
Invoke-Compiler "$jdk/java.exe" -Xmx3g -jar "$bt/lib/apksigner.jar" sign --ks $key --ks-pass "file:$pass" --v4-signing-enabled false --out "$b/signed.apk" "$b/merged.apk"
Invoke-Compiler "$jdk/java.exe" -Xmx3g -jar "$bt/lib/apksigner.jar" verify --verbose "$b/signed.apk"
Invoke-Compiler "$bt/zipalign.exe" -c 4 "$b/aligned.apk"
$perms=& "$bt/aapt2.exe" dump permissions "$b/signed.apk"
$perms
if ($LASTEXITCODE -ne 0 -or !(($perms -join " ").Contains("android.permission.INTERNET")) -or ($perms -match "uses-permission" | Where-Object {$_ -notmatch "android.permission.(INTERNET|USE_BIOMETRIC)"})){throw 'Permission check failed'}
Copy-Item -LiteralPath "$b/signed.apk" -Destination '../星笺塔罗-6.0本地推理版.apk' -Force
} finally {
    Pop-Location
}
