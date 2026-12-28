param(
  [Parameter(Mandatory=$true)][string]$NeqSimClasspath,
  [Parameter(Mandatory=$true)][string]$OutputDirectory,
  [ValidateSet('A','B','C','D')][string[]]$Layouts=@('A','B','C','D'),
  [ValidateSet('Saved','Refit','CheckSaved')][string]$Mode='Saved'
)
$ErrorActionPreference='Stop'
if(Test-Path -LiteralPath $OutputDirectory){throw 'Choose a new output directory.'}
$root=(New-Item -Type Directory -Path $OutputDirectory).FullName
function Invoke-TegStudyEntry([string]$Entry,[string[]]$Arguments=@()){
  & java @options "-Dprogress=$Entry.txt" "neqsim.process.ml.initialization.$Entry" @Arguments *> "$Entry.log"
  if($LASTEXITCODE){Get-Content -LiteralPath "$Entry.log" -Tail 16;throw "$Entry failed"}
}
foreach($layout in $Layouts){
  $run=(New-Item -Type Directory -Path "$root/$layout").FullName
  $full=(New-Item -Type Directory -Path "$run/full").FullName
  $bin=(New-Item -Type Directory -Path "$run/bin").FullName
  $variant=if($layout -eq 'A'){'A'}else{'BCD'}
  $folders=@("$PSScriptRoot/java/$variant","$PSScriptRoot/java/common","$PSScriptRoot/java/learned")
  $sources=(Get-ChildItem -LiteralPath $folders -Filter '*.java' -File).FullName
  & javac -encoding UTF-8 -proc:none --release 17 -cp $NeqSimClasspath -d $bin @sources
  if($LASTEXITCODE){throw "Compilation failed for $layout"}
  Copy-Item -LiteralPath "$PSScriptRoot/$layout/TEG_process.json" -Destination $run
  Copy-Item -LiteralPath "$PSScriptRoot/$layout/scenarios.json" -Destination $full
  $options=@('-Xms115m','-Xmx368m','-XX:+UseSerialGC','-XX:ActiveProcessorCount=2','-Djava.awt.headless=true',
    "-Dlayout=$layout",'-Dquiet=true','-Dweight=slow','-Dhistory=6','-Dridge=.00002','-cp',"$bin;$NeqSimClasspath")
  Push-Location -LiteralPath $run
  try{
    if($Mode -eq 'Refit'){
      Invoke-TegStudyEntry Survey
      Invoke-TegStudyEntry Bench @('blend25','blend25_adaptive_eq')
    }else{
      Copy-Item -LiteralPath "$PSScriptRoot/$layout/frozen.json","$PSScriptRoot/$layout/nominal.json" -Destination $full
      if($Mode -eq 'CheckSaved'){Invoke-TegStudyEntry SafetyCheck}
      else{Invoke-TegStudyEntry Bench @('--saved')}
    }
  }finally{Pop-Location}
}
