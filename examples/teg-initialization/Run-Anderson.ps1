param(
  [Parameter(Mandatory=$true)][string]$NeqSimClasspath,
  [Parameter(Mandatory=$true)][string]$OutputDirectory,
  [ValidateSet('A','B','C','D')][string[]]$Layouts=@('A','B','C','D'),
  [switch]$OnlyBuild
)
$ErrorActionPreference='Stop'
if(Test-Path -LiteralPath $OutputDirectory){throw 'Use a new output directory.'}
$root=(New-Item -Type Directory -Path $OutputDirectory).FullName
foreach($k in $Layouts){
  $run=(New-Item -Type Directory -Path "$root/$k").FullName
  $full=(New-Item -Type Directory -Path "$run/full").FullName
  $bin=(New-Item -Type Directory -Path "$run/bin").FullName
  $variant=if($k -eq 'A'){'A'}else{'BCD'}
  $sources=(Get-ChildItem -LiteralPath "$PSScriptRoot/java/$variant","$PSScriptRoot/java/common" -Filter '*.java' -File).FullName
  & javac -proc:none -encoding UTF-8 --release 17 -cp $NeqSimClasspath -d $bin @sources
  if($LASTEXITCODE){throw "Compilation failed for $k"}
  Copy-Item -LiteralPath "$PSScriptRoot/$k/TEG_process.json" -Destination $run
  Copy-Item -LiteralPath "$PSScriptRoot/$k/scenarios.json" -Destination $full
  if($OnlyBuild){Write-Output "Built $k";continue}
  Push-Location -LiteralPath $run
  try{
    & java '-Xms70m' '-Xmx294m' '-XX:ActiveProcessorCount=2' '-XX:+UseSerialGC' '-Djava.awt.headless=true' "-Dlayout=$k" '-Dprogress=automatic.txt' -cp "$bin;$NeqSimClasspath" neqsim.process.ml.initialization.AutomaticStudy *> automatic.log
    if($LASTEXITCODE){Get-Content automatic.log -Tail 12;throw "Solve failed for $k"}
  }finally{Pop-Location}
}
