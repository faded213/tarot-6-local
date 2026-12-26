Push-Location $PSScriptRoot/..
try{
$m='D:/ai/1/2/Sharp-MiniCPM5-2B-Q6_K_XL/Sharp-MiniCPM5-2B-Q6_K_XL.gguf'
if((Get-FileHash $m).Hash -ne '0722928B41FAE86210EE2A78F1BA49C6EB682CD4D65AE5433D976E255FF336CA'){throw 'unexpected GGUF'}
$ErrorActionPreference="Stop"
$z=[IO.Compression.ZipFile]::Open((Join-Path $PWD "work/modelparts.zip"),"Create")
$src=[IO.File]::OpenRead($m)
$buf=New-Object byte[] (1MB)
try{
 $part=0
 while($src.Position -lt $src.Length){
 $entry=$z.CreateEntry(('assets/weights/p{0:D2}.dat' -f $part),[IO.Compression.CompressionLevel]::Optimal)
 $w=$entry.Open()
 try{for($i=0;$i -lt 128;$i++){$n=$src.Read($buf,0,$buf.Length);if($n -eq 0){break};$w.Write($buf,0,$n)}}finally{$w.Dispose()}
 $part++
 }
}finally{$src.Dispose();$z.Dispose()}
(Get-Item work/modelparts.zip).Length
}finally{Pop-Location}
