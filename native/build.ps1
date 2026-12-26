param([switch]$Desktop)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot/../../work"
try {
$env:TEMP=$env:TMP=$env:TMPDIR=$pwd.Path
$env:ZIG_GLOBAL_CACHE_DIR="$pwd/zglobal"
$env:ZIG_LOCAL_CACHE_DIR="$pwd/zlocal"
$zig='.\zig6\ziglang\zig.exe'
$jdk=(Get-ChildItem java/*/include/jni.h|Select-Object -First 1).DirectoryName
$base=@('cc','-O2','-Wno-deprecated-declarations','-Isnap/llama-b13683/include',"-I$jdk",'../星笺6/native/reader.c','-shared')
if($Desktop){
 & $zig @base "-I$jdk/win32" -DGGML_SHARED -DLLAMA_SHARED win6/llama.dll win6/ggml.dll win6/ggml-base.dll -o win6/reader.dll
}else{
 & $zig @base -target aarch64-linux-android -ffreestanding -fno-stack-protector -nostdlib '-I../星笺6/native/shim' '-Wl,-z,max-page-size=16384' '-Wl,-soname,libreader.so' arm/llama-b13683/libllama.so arm/llama-b13683/libggml.so arm/llama-b13683/libggml-base.so -o libreader.so
}
if($LASTEXITCODE){throw 'Native compilation failed'}
}finally{Pop-Location}

