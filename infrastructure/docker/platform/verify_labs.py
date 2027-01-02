"""CC-141 and CC-142 minimum: real HTTPS admission, disposable DBs and synthetic data.

Worker execution and grade publication are outside this verifier. Runtime is a fixture.
"""
import argparse
import base64
import time
import contextlib
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import tempfile
from datetime import datetime, timedelta, timezone
from uuid import UUID
from urllib.parse import urlencode

import verify_identity as stack
from verify_classroom import fixture
from platform_env import AUTH, USER, GATEWAY, PROBLEM, LEARNING, generate

SUBMISSION = 'submission-service'
SERVICES = (AUTH, USER, PROBLEM, LEARNING, SUBMISSION, GATEWAY)


def prepare():
    sql = (stack.ROOT / 'backend/submission-service/src/test/resources/cc68/problem-fixture.sql').read_text(encoding='utf-8')
    sql = sql.replace("000000000068',true);", "000000000068',true,'basic');")
    subprocess.run(['docker', 'exec', '-i', stack.databases[PROBLEM], 'psql', '-U', 'postgres', '-d', 'problem_test'],
                   input=sql, text=True, check=True, stdout=subprocess.DEVNULL)
    comparator = stack.sql(PROBLEM, """set search_path=problem_v1,public;
        update version_control set active_suite='s68' where problem_version_id='v68';
        update problem_version set published_at=now() where problem_version_id='v68';
        update problem set current_version_id='v68',state='PUBLISHED' where problem_id='p68';
        select comparator_version_id from version_control where problem_version_id='v68'""")
    env = stack.settings[SUBMISSION]
    env.update(AMQP_USER='fixture', AMQP_PASSWORD=secrets.token_hex(24), MANAGEMENT_HEALTH_RABBIT_ENABLED='false',
               JUDGING_RELAY_ENABLED='false', SPRING_RABBITMQ_PORT='1')
    registry = json.loads(env['SPRING_APPLICATION_JSON'])
    grading = str(UUID(bytes=hashlib.md5(b'grading:s68', usedforsecurity=False).digest(), version=3))
    registry['judging.profiles'] = [dict(configId='cc141-fixture', language='C', testSuiteVersionId='s68',
        comparatorVersionId=comparator, gradingConfigId=grading, runtimeDigest='sha256:' + 'a' * 64,
        engineRevision='fixture', toolchain='fixture', compileArgs=['cc'], runArgs=['./a.out'],
        verifiedAt='2026-01-01T00:00:00Z', cpuMs=1000, wallMs=5000, memoryBytes=268435456, active=True)]
    env['SPRING_APPLICATION_JSON'] = json.dumps(registry)


def run():
    cases = []

    def call(label, path, expected=200, session=None, method='GET', body=None, headers=None, target=GATEWAY):
        h = dict(headers or {})
        if session:
            h['Authorization'] = 'Bearer ' + session['accessToken']
        if method == 'POST':
            h.setdefault('Idempotency-Key', secrets.token_hex(16))
        actual, data = stack.request(target, path, method, body, h)
        cases.append(dict(issue='CC-142' if label.startswith('CC-142') else 'CC-141', case=label, expected=expected, actual=actual))
        print(label, 'expected', expected, 'actual', actual, flush=True)
        if actual != expected:
            raise AssertionError(label + ' unexpected status; code=' + str(data.get('code')))
        return data

    credentials = fixture('cc141-teacher', True)
    teacher = call('Giảng viên đăng nhập', '/api/v1/auth/sessions', 201, method='POST', body=credentials)
    student = call('Sinh viên đăng nhập', '/api/v1/auth/sessions', 201, method='POST', body=fixture('cc141-student', False))
    other = call('Người ngoài đăng nhập', '/api/v1/auth/sessions', 201, method='POST', body=fixture('cc141-other', False))
    clazz = call('Tạo lớp', '/api/v1/classes', 201, teacher, 'POST', {'title': 'Lab kiểm chứng CC-141'})['classId']
    root = '/api/v1/classes/' + clazz
    invite = call('Phát mã mời', root + '/invitations', 201, teacher, 'POST', {'expiresAt': (datetime.now(timezone.utc) + timedelta(days=1)).isoformat()})
    member = call('Sinh viên tham gia', '/api/v1/class-memberships', 200, student, 'POST', {'code': invite['code']})['membershipId']
    metadata = call('Learning đọc metadata thật qua ủy quyền', root + '/lab-problem-versions/v68', 200, teacher)
    assert metadata['groupKeys'] == ['basic'] and 'testCaseIds' not in metadata and 'groups' not in metadata
    call('Sinh viên không được đọc metadata quản lý', root + '/lab-problem-versions/v68', 404, student)
    now = datetime.now(timezone.utc)
    item = dict(problemVersionId='v68', mode='ALL_OR_NOTHING', maxScore='3', languages=['C'], weights=[],
                aiPolicy=dict(preset='LIMITED', allowedFunctions=['AI-01', 'AI-02', 'AI-03'], maxHintLevel=2, reason='Lab giả'))
    body = dict(title='Lab ba chế độ', opensAt=(now-timedelta(minutes=1)).isoformat(), deadlineAt=(now+timedelta(hours=1)).isoformat(),
                timeZone='Asia/Ho_Chi_Minh', maxScore='10', audienceMembershipIds=[member],
                items=[item, {**item, 'mode': 'PARTIAL', 'maxScore': '2'},
                       {**item, 'mode': 'SUBTASK', 'maxScore': '5', 'weights': [{'groupKey': 'basic', 'weight': '5'}]}])
    call('Chặn tổng điểm sai', root+'/labs', 422, teacher, 'POST', {**body, 'maxScore': '9'})
    draft = call('Lưu nháp máy chủ', root+'/lab-drafts', 201, teacher, 'POST', body)
    draft_path = root+'/lab-drafts/'+draft['draftId']
    assert call('Mở lại nháp', draft_path, 200, teacher)['input']['title'] == body['title']
    call('Nháp không lộ cho sinh viên', draft_path, 404, student)
    lab = call('Giao Lab ba chế độ', draft_path+'/publications', 201, teacher, 'POST', headers={'If-Match': '"1"'})
    assert [i['setup']['mode'] for i in lab['items']] == ['ALL_OR_NOTHING', 'PARTIAL', 'SUBTASK']
    path = root+'/labs/'+lab['labId']
    call('Đọc Lab được giao', path, 200, student)
    call('Người ngoài không đọc Lab', path, 404, other)
    stack.sql(PROBLEM, """SET search_path=problem_v1,public;
        INSERT INTO problem_version VALUES ('v69','p68',2,'Fixture mới','EASY','nội dung mới','x','x','x',ARRAY['C'],1000,256,gen_random_uuid(),'fixture');
        UPDATE problem_version SET published_at=now() WHERE problem_version_id='v69';
        UPDATE problem SET current_version_id='v69' WHERE problem_id='p68'""")
    pinned = call('Đổi đề gốc vẫn đọc bản v68 được giao', '/api/v1/problems/p68/versions/v68', 200, student)
    assert pinned['problem']['problemVersionId'] == 'v68' and pinned['statement'] == 'x'
    unchanged = call('Snapshot Lab không đổi sau đề v69', path, 200, student)
    assert unchanged == lab
    receipt = None
    for item in lab['items']:
        request = dict(problemVersionId='v68', language='C', sourceCode='int main(void){return 0;}', labItemId=item['labItemId'])
        key = secrets.token_hex(16)
        receipt = call('CC-142 nộp thật '+item['setup']['mode'], '/api/v1/submissions', 201, student, 'POST', request, {'Idempotency-Key': key})
        replay = call('CC-142 gửi lặp cùng biên nhận', '/api/v1/submissions', 201, student, 'POST', request, {'Idempotency-Key': key})
        assert replay == receipt and receipt['eligibleForGrade'] is True
        call('CC-142 đổi mã cùng khóa bị chặn', '/api/v1/submissions', 409, student, 'POST', {**request, 'sourceCode': 'int main(void){return 1;}'}, {'Idempotency-Key': key})
    assert stack.sql(SUBMISSION, 'SELECT count(*) FROM submission_receipt') == '3'
    assert stack.sql(LEARNING, "SELECT count(*) FROM learning_v1.lab_grade_operation WHERE state='PENDING'") == '3'
    call('CC-142 người khác không đọc biên nhận', '/api/v1/submissions/'+receipt['receiptId'], 404, other)
    # Fixture changes source visibility after assignment. Version access must come from Learning.
    stack.sql(PROBLEM, "UPDATE problem_v1.problem SET visibility='CLASS' WHERE problem_id='p68'")
    call('Đọc đề riêng qua quyền Lab thật', '/api/v1/problems/p68/versions/v68', 200, student)
    call('Người ngoài không đọc đề riêng', '/api/v1/problems/p68/versions/v68', 404, other)
    call('Không rút ngắn hạn', path+'/deadline-versions', 422, teacher, 'POST', {'deadlineAt': (now+timedelta(minutes=30)).isoformat(), 'reason':'Rút ngắn'}, {'If-Match':'"1"'})
    call('Gia hạn và phiên bản mới', path+'/deadline-versions', 201, teacher, 'POST', {'deadlineAt': (now+timedelta(hours=2)).isoformat(), 'reason':'Gia hạn chung'}, {'If-Match':'"1"'})
    call('Rời lớp khi Lab còn hạn', root+'/me/membership', 204, student, 'DELETE')
    call('Vào lại lớp không tự có Lab', '/api/v1/class-memberships', 200, student, 'POST', {'code':invite['code']})
    call('Chưa xác nhận thì không đọc Lab cũ', path, 404, student)
    call('Giảng viên khôi phục quyền có lý do', root+'/lab-access-restorations', 201, teacher, 'POST',
        dict(labId=lab['labId'],membershipId=member,reason='Xác nhận lại sinh viên giả'))
    call('Khôi phục đọc đúng Lab đã giao', path, 200, student)
    assert stack.sql(LEARNING, "SELECT count(*) FROM learning_v1.lab_outbox WHERE event_type='LabAssigned'") == '2'
    stack.sql(LEARNING, f"UPDATE learning_v1.lab_deadline_version SET due_at=clock_timestamp()-interval '1 second' WHERE lab_id='{UUID(lab['labId'])}'")
    late = call('CC-142 nộp muộn vẫn nhận để luyện', '/api/v1/submissions', 201, student, 'POST', request)
    assert late['eligibleForGrade'] is False
    call('Không mở lại Lab hết hạn', path+'/deadline-versions', 409, teacher, 'POST', {'deadlineAt': (now+timedelta(hours=3)).isoformat(), 'reason':'Mở lại'}, {'If-Match':'"3"'})
    call('Rời lớp', root+'/me/membership', 204, student, 'DELETE')
    call('CC-142 thu hồi quyền chặn lần nộp mới', '/api/v1/submissions', 403, student, 'POST', request)
    call('Phiên cũ không đọc đề riêng', '/api/v1/problems/p68/versions/v68', 404, student)
    assert stack.sql(LEARNING, "SELECT count(*) FROM learning_v1.lab_outbox WHERE event_type='LabAccessRevoked'") == '2'
    # Only the explicit Submission workload may register grade source operations.
    basic = base64.b64encode(('submission-service:' + stack.settings[SUBMISSION]['IDENTITY_SUBMISSION_SECRET']).encode()).decode()
    workload = call('CC-142 cấp scope riêng cho đăng ký', '/internal/v1/token', 200, method='POST',
        body='grant_type=client_credentials&scope=grade-operation:register',
        headers={'Content-Type':'application/x-www-form-urlencoded', 'Authorization':'Basic '+basic}, target=AUTH)
    call('CC-142 workload không dùng thay ủy quyền sinh viên',
        '/internal/v1/learning/lab-items/'+item['labItemId']+'/admissions/'+str(UUID(int=141)), 403,
        method='PUT', body=dict(operationId=str(UUID(int=141)), userId=student['userId'], problemVersionId='v68', language='C', inputFingerprint='fixture'),
        headers={'Authorization':'Bearer '+workload['access_token']}, target=LEARNING)
    call('CC-142 scope admission không cấp bằng client_credentials', '/internal/v1/token', 403, method='POST',
        body='grant_type=client_credentials&scope=submission:admission',
        headers={'Content-Type':'application/x-www-form-urlencoded', 'Authorization':'Basic '+basic}, target=AUTH)
    verify_metadata_scope(cases, credentials)
    stack.browser = dict(credentials=credentials, classId=clazz)
    return cases


def verify_metadata_scope(cases, credentials):
    # Synthetic owner only: compare the same subject/roles under session vs delegation.
    user = str(UUID(stack.sql(AUTH, "SELECT user_id FROM auth_v1.account WHERE email_key='cc141-teacher@example.invalid'")))
    stack.sql(AUTH, f"INSERT INTO auth_v1.account_role(user_id,system_role,granted_by) VALUES ('{user}','ADMIN','{user}'),('{user}','CONTENT_EDITOR','{user}')")
    stack.sql(PROBLEM, f"INSERT INTO problem_v1.problem_editor(problem_id,user_id,manage_tests,can_publish) VALUES ('p68','{user}',true,true)")
    status, session = stack.request(GATEWAY, '/api/v1/auth/sessions', 'POST', credentials)
    assert status == 201
    basic = base64.b64encode(('learning-service:' + stack.settings[LEARNING]['IDENTITY_LEARNING_SECRET']).encode()).decode()
    status, grant = stack.request(AUTH, '/internal/v1/token', 'POST', urlencode(dict(
        grant_type='urn:ietf:params:oauth:grant-type:token-exchange', subject_token=session['accessToken'],
        subject_token_type='urn:ietf:params:oauth:token-type:access_token', audience='problem-service', scope='lab:metadata:read')),
        {'Content-Type':'application/x-www-form-urlencoded','Authorization':'Basic '+basic})
    assert status == 200
    ordinary = {'Authorization':'Bearer '+session['accessToken']}
    delegated = {'Authorization':'Bearer '+grant['access_token']}
    draft = dict(title='Synthetic authorization regression',difficulty='EASY',statement='x',inputSpec='x',outputSpec='x',constraints='x',languages=['C'],topics=[],tags=[],memoryLimitBytes=268435456,timeLimitMs=1000,referenceSolutionRef='fixture-reference')
    probes = [
        ('Session admin read', '/api/v1/admin/problems/p68/versions/v68', ordinary, 'GET', None, 200),
        ('Metadata delegation reads metadata', '/internal/v1/problem/problem-versions/v68/lab-metadata', delegated, 'GET', None, 200),
        ('Metadata delegation denied admin read', '/api/v1/admin/problems/p68/versions/v68', delegated, 'GET', None, 401),
        ('Session admin creates draft', '/api/v1/admin/problems', ordinary, 'POST', draft, 201),
        ('Metadata delegation denied admin write', '/api/v1/admin/problems', delegated, 'POST', draft, 401),
    ]
    for label, path, headers, method, body, expected in probes:
        status, _ = stack.request(PROBLEM, path, method, body, {**headers, 'Idempotency-Key':secrets.token_hex(16)})
        cases.append(dict(issue='CC-141',case=label,expected=expected,actual=status))
        print(label, 'expected', expected, 'actual', status, flush=True)
        assert status == expected, label


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--browser-state', type=Path, help='Ignored local file for synthetic browser credentials; removed on exit')
    parser.add_argument('--release-file', type=Path, help='End the optional browser hold by creating this ignored local file')
    args = parser.parse_args()
    if bool(args.browser_state) != bool(args.release_file):
        parser.error('Use --browser-state and --release-file together')
    if args.report.exists():
        raise SystemExit('Report already exists; choose a new evidence path')
    with contextlib.ExitStack() as cleanup:
        stack.cleanup = cleanup
        stack.folder = Path(cleanup.enter_context(tempfile.TemporaryDirectory())).resolve()
        stack.runtime = {k:v for k,v in os.environ.items() if k.upper() in {'PATH','SYSTEMROOT','TEMP','TMP','USERPROFILE','LANG'}}
        stack.ports = {}
        with contextlib.ExitStack() as bindings:
            for service in SERVICES:
                sock = bindings.enter_context(socket.socket()); sock.bind(('127.0.0.1',0)); stack.ports[service] = sock.getsockname()[1]
        stack.settings = generate(stack.folder/'keys', stack.ports)
        credential = secrets.token_hex(32)
        stack.settings[AUTH]['IDENTITY_SUBMISSION_SECRET'] = stack.settings[SUBMISSION]['IDENTITY_SUBMISSION_SECRET'] = credential
        for service in SERVICES:
            stack.settings[service].update(SPRING_PROFILES_ACTIVE='local', SPRING_APPLICATION_JSON=json.dumps({
                f'spring.cloud.discovery.client.simple.instances.{peer}[0].uri': f'https://127.0.0.1:{stack.ports[peer]}' for peer in SERVICES
            }))
        stack.tls = ssl.create_default_context(cafile=str(stack.folder/'keys/ca.pem'))
        stack.databases = {}
        for service in SERVICES:
            if service == GATEWAY: continue
            password = secrets.token_urlsafe(32)
            cid, (port,) = stack.container('postgres:16', [5432], '--label', 'task=CC-141', '--label', 'fixture=verify_labs', '-e', 'POSTGRES_PASSWORD='+password, '-e', 'POSTGRES_DB='+stack.database(service))
            stack.databases[service] = cid
            stack.settings[service].update(SPRING_DATASOURCE_URL=f'jdbc:postgresql://127.0.0.1:{port}/{stack.database(service)}', DB_USERNAME='postgres', DB_PASSWORD=password)
        stack.settings[AUTH].update(SPRING_MAIL_HOST='127.0.0.1', AUTH_SMTP_STARTTLS='false', MANAGEMENT_HEALTH_MAIL_ENABLED='false')
        for service in (AUTH, USER, PROBLEM): stack.start(service); stack.ready(service)
        # Exercise the actual V1 -> V2 migration with retained classroom data.
        stack.settings[LEARNING]['SPRING_FLYWAY_TARGET'] = '1'
        learning = stack.start(LEARNING); stack.ready(LEARNING)
        stack.sql(LEARNING, "INSERT INTO learning_v1.learning_class(title,created_by) VALUES ('cc141-upgrade-probe',gen_random_uuid())")
        stack.stop(learning)
        del stack.settings[LEARNING]['SPRING_FLYWAY_TARGET']
        stack.start(LEARNING); stack.ready(LEARNING)
        assert stack.sql(LEARNING, "SELECT count(*) FROM learning_v1.learning_class WHERE title='cc141-upgrade-probe'") == '1'
        assert stack.sql(LEARNING, "SELECT count(*) FROM learning_v1.flyway_schema_history WHERE version='2' AND success") == '1'
        prepare()
        stack.start(SUBMISSION); stack.ready(SUBMISSION)
        stack.start(GATEWAY); stack.ready(GATEWAY)
        try:
            cases = run()
            cid = stack.databases[LEARNING]
            stack.docker('exec', cid, 'pg_dump', '-U', 'postgres', '-Fc', '-f', '/tmp/labs.dump', stack.database(LEARNING))
            stack.docker('exec', cid, 'createdb', '-U', 'postgres', 'lab_restore')
            stack.docker('exec', cid, 'pg_restore', '-e', '-U', 'postgres', '-d', 'lab_restore', '/tmp/labs.dump')
            restored = stack.docker('exec', cid, 'psql', '-U', 'postgres', '-d', 'lab_restore', '-Atqc',
                "SELECT (SELECT count(*) FROM learning_v1.lab_item_version)||'|'||(SELECT count(*) FROM learning_v1.lab_grade_operation WHERE state='PENDING')")
            assert restored == '3|4'
            cases += [dict(issue='CC-141',case='Nâng V1 lên V2 giữ lớp cũ',expected=1,actual=1),
                      dict(issue='CC-141',case='Dump/restore giữ 3 snapshot',expected=3,actual=3),
                      dict(issue='CC-142',case='Dump/restore giữ 4 PENDING',expected=4,actual=4)]
            if args.browser_state:
                # Local synthetic accounts only. No session/workload token is serialized.
                stack.sql(PROBLEM, "UPDATE problem_v1.problem SET visibility='PUBLIC',current_version_id='v68' WHERE problem_id='p68'")
                args.browser_state.parent.mkdir(parents=True, exist_ok=True)
                args.browser_state.write_text(json.dumps({**stack.browser, 'gateway':'https://127.0.0.1:'+str(stack.ports[GATEWAY]),
                    'ca':str(stack.folder/'keys/ca.pem')}), encoding='utf-8')
                cleanup.callback(args.browser_state.unlink, missing_ok=True)
                print('Synthetic browser fixture ready; release by creating the requested file', flush=True)
                until = time.monotonic() + 1200
                while not args.release_file.exists() and time.monotonic() < until:
                    time.sleep(.5)
                args.release_file.unlink(missing_ok=True)
        except Exception:
            diagnostic = args.report.with_suffix('.diagnostic.txt')
            # Spring exceptions only; never emit request bodies, tokens or environment variables.
            lines = []
            for service in SERVICES:
                log = (stack.folder/(service+'.log')).read_text(encoding='utf-8', errors='replace')
                lines += [service+': '+line for line in log.splitlines() if 'Exception:' in line or 'ERROR:' in line or 'Caused by:' in line][-12:]
            diagnostic.write_text('\n'.join(lines), encoding='utf-8')
            raise
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(dict(issues=['CC-141','CC-142'], runtime='fixture; no worker', cases=cases), ensure_ascii=False, indent=2), encoding='utf-8')


if __name__ == '__main__': main()
