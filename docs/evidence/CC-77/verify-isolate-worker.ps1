# Run from the repository root on Windows PowerShell 7 with JDK 21 and Docker Desktop.
# Uses only the supplied Linux test guest, its dedicated Isolate slot 0 and disposable databases.
param(
    [Parameter(Mandatory)] [string] $guest,
    [Parameter(Mandatory)] [string] $privateKeyPath,
    [Parameter(Mandatory)] [string] $knownHostsPath,
    [Parameter(Mandatory)] [string] $hostKeyAlias
)
if ($guest -notmatch '^[A-Za-z0-9._-]+@[A-Za-z0-9.-]+$') { throw 'Expected user@host for the test guest' }
$privateKeyPath=(Resolve-Path -LiteralPath $privateKeyPath).Path
$knownHostsPath=(Resolve-Path -LiteralPath $knownHostsPath).Path
$ErrorActionPreference='Stop'
$acdir=Join-Path $env:TEMP ('cc77-live-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $acdir|Out-Null
Write-Output "Fixture logs in $acdir"
$ports=@{auth=58181;problem=58183;submission=58184}
$peers=@()
$javaPids=@{}
$report=Join-Path $acdir 'result.txt'
$db=$null
$rabbit=$null
$generated=[guid]::NewGuid().ToString('N')
$env:DB_USERNAME=$env:SPRING_DATASOURCE_USERNAME='postgres'
$env:DB_PASSWORD=$env:SPRING_DATASOURCE_PASSWORD=$generated
$a=[guid]::NewGuid().ToString('N')
$env:IDENTITY_JUDGING_WORKERS="alpha:${a}"
$env:IDENTITY_GATEWAY_SECRET=[guid]::NewGuid().ToString('N')
$env:IDENTITY_USER_SECRET=[guid]::NewGuid().ToString('N')
$env:IDENTITY_PROBLEM_SECRET=[guid]::NewGuid().ToString('N')
$env:PROBLEM_CURSOR_SECRET=[guid]::NewGuid().ToString('N')
$env:SERVER_SSL_KEY_STORE_PASSWORD=[guid]::NewGuid().ToString('N')
$ks=Join-Path $acdir 'peer.p12'
$env:SERVER_SSL_KEY_STORE=$env:EUREKA_CLIENT_TLS_TRUST_STORE='file:'+($ks.Replace('\','/'))
$env:EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=$env:SERVER_SSL_KEY_STORE_PASSWORD
$env:EUREKA_CLIENT_ENABLED='false'
$env:SPRING_CLOUD_DISCOVERY_CLIENT_SIMPLE_INSTANCES_AUTH_SERVICE_0_URI='https://127.0.0.1:58181'
$env:SPRING_APPLICATION_JSON='{"spring.cloud.discovery.client.simple.instances":{"auth-service":[{"uri":"https://127.0.0.1:58181"}],"submission-service":[{"uri":"https://127.0.0.1:58184"}],"problem-service":[{"uri":"https://127.0.0.1:58183"}]}}'
$env:SERVER_ADDRESS='127.0.0.1'
$env:JUDGING_RELAY_ENABLED='true'
$env:JUDGING_RECOVERY_ENABLED='true'
$env:SPRING_RABBITMQ_HOST='127.0.0.1'
$env:SPRING_RABBITMQ_PORT='56768'
$guestDir='cc77-e2e-'+[guid]::NewGuid().ToString('N').Substring(0,10)
$sshOpts=@('-F','NUL','-i',$privateKeyPath,'-o','IdentitiesOnly=yes','-o',"UserKnownHostsFile=$knownHostsPath",'-o',"HostKeyAlias=$hostKeyAlias",'-o','BatchMode=yes','-o','ConnectTimeout=5','-o','StrictHostKeyChecking=yes')
$tunnel=$null
function Guest($command77) {
    & ssh.exe @sshOpts $guest $command77
    if($LASTEXITCODE){throw 'guest command failed'}
}
function Query-TestDb($name,$statement) {
    $rows=& docker exec $db psql -XqAt -v ON_ERROR_STOP=1 -U postgres -d $name -c $statement
    if($LASTEXITCODE){throw "query failed for $name"}
    $rows
}
function Wait-RunState($id,$state,$seconds) {
    for($poll=0;$poll -lt $seconds;$poll++){
        if((Query-TestDb submission_test "SELECT state FROM judging_run WHERE judging_run_id='$id'") -eq $state){return}
        Start-Sleep 1
    }
    Query-TestDb submission_test "SELECT r.state,r.technical_verdict,a.state,a.failure_code FROM judging_run r LEFT JOIN judging_attempt a USING(judging_run_id) WHERE r.judging_run_id='$id'"
    Query-TestDb judging_test "SELECT state,failures FROM judging_delivery WHERE run_id='$id'"
    throw "Run $id did not reach $state"
}
keytool -genkeypair -alias fixture -keyalg RSA -storetype PKCS12 -keystore $ks -storepass:env SERVER_SSL_KEY_STORE_PASSWORD -dname CN=localhost -ext SAN=dns:localhost,ip:127.0.0.1 -validity 2
if($LASTEXITCODE){throw 'keytool'}
try {
    $db=docker run --rm -d -p 127.0.0.1:56468:5432 -e "POSTGRES_PASSWORD=$generated" postgres:17
    if(!$db){throw 'postgres unavailable'}
    Start-Sleep 4
    $rabbit=docker run --rm -d -e 'RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS=+S 2:2' -p 127.0.0.1:56768:5672 rabbitmq:3.13.7-management
    if(!$rabbit){throw 'rabbit'}
    docker exec $db createdb -U postgres judging_test
    Push-Location backend/submission-service
    try {
        .\mvnw.cmd -B -ntp -DskipTests package *> "$env:TEMP/cc77-sub-package.log"
        if($LASTEXITCODE){Get-Content "$env:TEMP/cc77-sub-package.log" -Tail 12;throw 'package'}
    } finally {Pop-Location}
    foreach($svc in 'auth','problem','submission'){
        docker exec $db createdb -U postgres "${svc}_test"
        if($LASTEXITCODE){throw "createdb $svc"}
        $env:SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:56468/${svc}_test"
        $env:SERVER_PORT=[string]$ports[$svc]
        $jar=(Get-ChildItem "backend/$svc-service/target/$svc-service-*.jar"|Sort-Object LastWriteTime -Descending|Select-Object -First 1).FullName
        if(!$jar){throw "missing $svc jar"}
        $peers+=Start-Process (Get-Command java.exe | Select-Object -First 1 -ExpandProperty Source) -ArgumentList @('-XX:ActiveProcessorCount=2','-Xmx256m','-jar',('"' + $jar + '"')) -PassThru -WindowStyle Hidden -RedirectStandardOutput "$acdir/$svc.log" -RedirectStandardError "$acdir/$svc.err"
    }
    for($i=0;$i -lt 90;$i++){
        $ready=@(Get-ChildItem "$acdir/*.log"|Select-String 'Started (Auth|Problem|Submission)ServiceApplication').Count
        if($ready -eq 3){break}
        $dead=@($peers|Where-Object HasExited).Count
        if($dead){break}
        Start-Sleep 1
    }
    if($ready -ne 3){
        Get-ChildItem "$acdir/*.log"|Select-String 'Caused by:|APPLICATION FAILED' |ForEach-Object {$_.Filename + ' ' + ($_.Line.Substring(0,[Math]::Min(180,$_.Line.Length)))}|Select-Object -First 5
        throw "Only $ready services started"
    }
    foreach($svc in 'auth','problem','submission'){
        $listener=Get-NetTCPConnection -LocalPort $ports[$svc] -State Listen | Select-Object -First 1
        $process=Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
        if($process.CommandLine -notlike "*$svc-service-*.jar*"){throw 'fixture process identity'}
        $javaPids[$svc]=$listener.OwningProcess
    }
    $dir='backend/submission-service/src/test/resources/cc68'
    $oldInsert="INSERT INTO test_content VALUES ('00000000-0000-0000-0000-000000000068','0');"
    $newInsert=@'
INSERT INTO test_content VALUES ('00000000-0000-0000-0000-000000000068','B');
INSERT INTO test_content VALUES ('00000000-0000-0000-0000-000000000069',E'PROCESS_LIMIT_OK\nOPEN_FILE_LIMIT_OK\n');
'@
    $psql=(Get-Content "$dir/problem-fixture.sql" -Raw).Replace($oldInsert,$newInsert).Replace("'00000000-0000-0000-0000-000000000068',true);","'00000000-0000-0000-0000-000000000069',true);")
    $psql|docker exec -i $db psql -Xq -v ON_ERROR_STOP=1 -U postgres -d problem_test
    if($LASTEXITCODE){throw 'problem fixture'}
    $lock=Get-Content backend/judging-service/src/main/resources/runtime-lock.json -Raw|ConvertFrom-Json
    $profile=(Get-Content backend/judging-service/src/main/resources/runtimes.json -Raw|ConvertFrom-Json).profiles.C
    $runTemplate=(Get-Content "$dir/submission-fixture.sql" -Raw).
       Replace("'sha256:'||repeat('a',64)","'$($lock.runtimeArtifacts.C)'").
       Replace("'toolchain','fixture','compileArgs',jsonb_build_array('cc')","'toolchain','$($lock.toolchains.C)','compileArgs','$($profile.prepare|ConvertTo-Json -Compress -AsArray)'::jsonb").
       Replace("'runArgs',jsonb_build_array('./a.out')","'runArgs','$($profile.run|ConvertTo-Json -Compress -AsArray)'::jsonb")
    function Seed-Run($code,$key) {
        $sourceSql=$runTemplate.Replace("'fixture','f'","'$key','f'").Replace("'int main(){}'",('$src$'+$code+'$src$'))
        $result=@($sourceSql|docker exec -i $db psql -XqAt -v ON_ERROR_STOP=1 -U postgres -d submission_test)
        if($LASTEXITCODE -or $result[-1] -notmatch '^[a-f0-9-]{36}$'){throw 'submission fixture'}
        @($result)[-1]
    }
    $probeCode=Get-Content backend/judging-service/src/test/resources/isolate-limits.c -Raw
    $run=Seed-Run $probeCode 'resource-limits'
    $launch=@"
#!/usr/bin/env bash
set -euo pipefail
cd "`$HOME/$guestDir"
export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:56468/judging_test
export SPRING_DATASOURCE_USERNAME=postgres SPRING_DATASOURCE_PASSWORD=$generated
export SERVER_SSL_KEY_STORE="file:`$PWD/peer.p12"
export SERVER_SSL_KEY_STORE_PASSWORD=$env:SERVER_SSL_KEY_STORE_PASSWORD
export EUREKA_CLIENT_TLS_TRUST_STORE="`$SERVER_SSL_KEY_STORE"
export EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD="`$SERVER_SSL_KEY_STORE_PASSWORD"
export SPRING_APPLICATION_JSON='$env:SPRING_APPLICATION_JSON'
export EUREKA_CLIENT_ENABLED=false
export SERVER_ADDRESS=127.0.0.1 SERVER_PORT=58185
export SPRING_RABBITMQ_HOST=127.0.0.1 SPRING_RABBITMQ_PORT=56768
export JUDGING_WORKER_ID=alpha JUDGING_WORKER_SECRET=$a
echo `$`$ > worker.pid
exec java -XX:ActiveProcessorCount=2 -Xmx384m -jar worker.jar --judging.consumer.enabled=true --judging.worker.execution-enabled=true --judging.worker.runtime-root=/opt/cc77 --judging.worker.slot-root=/opt/cc77/slots --judging.worker.box-uid=60000 --judging.worker.reconcile-ms=1000
"@
    $launch=$launch.Replace("`r`n","`n")
    [IO.File]::WriteAllText("$acdir/run.sh",($launch.TrimEnd()+[char]10))
    Guest "umask 077; mkdir '$guestDir'"
    Push-Location backend/judging-service
    try {
        .\mvnw.cmd -B -ntp -DskipTests package *> "$env:TEMP/cc77-live-judging-build.log"
        if($LASTEXITCODE){Get-Content "$env:TEMP/cc77-live-judging-build.log" -Tail 15;throw 'judging package'}
    } finally {Pop-Location}
    $jar=(Get-ChildItem backend/judging-service/target/judging-service-*.jar|sort LastWriteTime -Descending|select -First 1).FullName
    Copy-Item $jar "$acdir/worker.jar"
    scp.exe @sshOpts "$acdir/peer.p12" "$acdir/worker.jar" "$acdir/run.sh" "${guest}:$guestDir/"
    if($LASTEXITCODE){throw 'upload'}
    $forward=@('-N','-o','ExitOnForwardFailure=yes','-R','127.0.0.1:58181:127.0.0.1:58181','-R','127.0.0.1:58183:127.0.0.1:58183','-R','127.0.0.1:58184:127.0.0.1:58184','-R','127.0.0.1:56468:127.0.0.1:56468','-R','127.0.0.1:56768:127.0.0.1:56768')
    $tunnel=Start-Process ssh.exe -ArgumentList ($sshOpts+$forward+@($guest)) -PassThru -WindowStyle Hidden -RedirectStandardError "$acdir/tunnel.err"
    Start-Sleep 3
    if($tunnel.HasExited){Get-Content "$acdir/tunnel.err";throw 'SSH forward'}
    function Start-GuestWorker($name) {
        Guest "cd '$guestDir'; nohup bash run.sh </dev/null >'$name.log' 2>&1 &"
    }
    Start-GuestWorker first
    Wait-RunState $run FINISHED 60
    Write-Output 'REAL_ISOLATE_RESOURCE_CASE'
    Query-TestDb submission_test "SELECT r.state,r.technical_verdict,r.raw_score,t.outcome,t.cpu_ms,t.peak_bytes FROM judging_run r JOIN judging_attempt a ON a.attempt_id=r.selected_attempt_id JOIN judging_test_result t USING(attempt_id) WHERE r.judging_run_id='$run'"
    $verdict=Query-TestDb submission_test "SELECT technical_verdict FROM judging_run WHERE judging_run_id='$run'"
    if($verdict -ne 'AC'){throw 'resource probe failed'}
    Guest 'test ! -d /opt/cc77/slots/slot-0'
    $crashSource=@'
#include <stdio.h>
#include <unistd.h>
int main(void) { sleep(4); puts("PROCESS_LIMIT_OK"); puts("OPEN_FILE_LIMIT_OK"); return 0; }
'@
    $recovery=Seed-Run $crashSource 'crash-recovery'
    Guest "cd '$guestDir'; for i in `$(seq 1 300); do if pgrep -u 60000 -x main >/dev/null && test -f /opt/cc77/slots/slot-0/attempt; then kill -KILL `$(cat worker.pid); exit 0; fi; sleep 0.1; done; exit 1"
    $attempt=Query-TestDb submission_test "SELECT attempt_id FROM judging_attempt WHERE judging_run_id='$recovery' AND state='RUNNING'"
    if(!$attempt){throw 'crashed attempt not RUNNING'}
    Guest "test `$(cat /opt/cc77/slots/slot-0/attempt) = '$attempt'"
    Write-Output "WORKER_SIGKILL_PRESERVED_MARKER attempt=$attempt"
    Start-GuestWorker second
    Guest "test `$(cat /opt/cc77/slots/slot-0/attempt) = '$attempt'"
    Wait-RunState $recovery FINISHED 110
    Write-Output 'REAL_ISOLATE_RECOVERY_CASE'
    $attempts=@(Query-TestDb submission_test "SELECT attempt_no,lease_generation,state,coalesce(failure_code,'') FROM judging_attempt WHERE judging_run_id='$recovery' ORDER BY attempt_no")
    $attempts
    if($attempts.Count -ne 2 -or $attempts[0] -ne '1|1|EXPIRED|LEASE_EXPIRED' -or $attempts[1] -ne '2|2|FINISHED|'){
        throw 'Slot recovery must preserve the first lease and complete exactly one replacement attempt'
    }
    if((Query-TestDb submission_test "SELECT technical_verdict FROM judging_run WHERE judging_run_id='$recovery'") -ne 'AC'){throw 'replacement attempt failed'}
    Guest 'test ! -d /opt/cc77/slots/slot-0 && ! pgrep -u 60000 -x main && echo CLEAN_SLOT_NO_FIXTURE_PROCESS'
} finally {
    if($tunnel){
        try { Guest "cd '$guestDir'; if test -f worker.pid; then kill -TERM `$(cat worker.pid) 2>/dev/null || true; fi; rm -f peer.p12 run.sh" } catch {}
        if(!$tunnel.HasExited){Stop-Process -Id $tunnel.Id}
    }
    foreach($fixturePid in $javaPids.Values){Stop-Process -Id $fixturePid -ErrorAction SilentlyContinue}
    foreach($peer in $peers){if(!$peer.HasExited){Stop-Process -Id $peer.Id}}
    if($rabbit){docker stop -t 4 $rabbit|Out-Null}
    if($db){docker stop -t 4 $db|Out-Null}
    foreach($fixtureSecret in 'peer.p12','run.sh'){
        $secretPath=Join-Path $acdir $fixtureSecret
        if(Test-Path -LiteralPath $secretPath){Remove-Item -LiteralPath $secretPath}
    }
}
