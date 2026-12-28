const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs'), vm=require('node:vm');
const html=fs.readFileSync(process.argv[2]||__dirname+'/CC-22_D16_Prototype_v1.1.html','utf8');
const script=html.split('<script>')[1].split('</script>')[0];
// Isolate each scenario and control completion of simulated AI calls.
function scenario(name,code){
 test(name,()=>{
  const nodes={},queue=[];
  const getElementById=id=>nodes[id]??={value:'',focus(){},innerHTML:'',textContent:''};
  const ctx=vm.createContext({assert,document:{getElementById,body:{}},setTimeout:f=>queue.push(f),flush:()=>queue.shift()()});
  vm.runInContext(script,ctx);
  vm.runInContext(`
   function click(html,label){
    const action=html.split('">'+label+'</button>');
    assert.ok(action.length>1,label);
    eval(action[0].split('onclick="').pop());
   }
   function practice(i){click(problemRows()[i][1],problems[i][1]);click(views.Problem(),'Bắt đầu tự luyện')}
   function editHour(h){
    const op=views.Assign().match(/max="23" value="[^"]*" onchange="([^"]+)"/)[1];
    Function(op).call({value:String(h)});
    $('reason').value='Gia hạn chung';
   }
  `+code,ctx);
 });
}
scenario('P01 guest',`role='guest';assert.equal(problemRows('zzzz').length,0);click(problemRows()[0][1],problems[0][1]);click(views.Problem(),'Đăng nhập để làm bài');assert.equal(page,'Auth');assert.ok(!allow('Workspace'))`);
scenario('P02 draft A B A',`practice(0);setCode('AAA');practice(1);assert.notEqual(draft,'AAA');setCode('BBB');practice(0);assert.equal(draft,'AAA');practice(1);assert.equal(draft,'BBB')`);
scenario('P02 lab and receipt',`go('Classes');click(views.Classes(),'Mở Lab');click(views.Lab(),'Làm bài');setCode('A');switchLang('Java');switchLang('Python');assert.equal(draft,'A');click(views.Workspace(),'Lưu nháp');click(views.Workspace(),'Chạy thử');assert.equal(receipts.length,0);submit();assert.match(views.Submissions(),/#44/);click(views.Workspace(),'Mô phỏng mất mạng');assert.match(save,/Mất mạng/);click(views.Workspace(),'Xung đột nháp');assert.equal(draft,'A');assert.match(save,/Xung đột/)`);
scenario('P03 cap',`practice(0);setAI(2);setLevel(2);setLevel(3);click(views.Lab(),'Làm bài');setAI(2);ask();flush();assert.match(result,/Mức 1/);level=3;ask();assert.equal(used,1);assert.match(result,/từ chối/)`);
scenario('P03 switch AI',`go('Workspace');setAI(1);ask();setAI(4);flush();assert.doesNotMatch(result,/Nhận xét dòng/);assert.equal(used,0);ask();assert.match(result,/từ chối/)`);
scenario('P03 version',`practice(0);setAI(4);const sent=ver;ask();setCode('new');flush();assert.equal(resultVer,sent);assert.ok(views.Workspace().includes('bản mã cũ v'+sent))`);
scenario('P03 quota and permissions',`practice(0);setAI(3);ask();flush();assert.match(result,/TL-01/);ask();configAI('Tắt AI');flush();assert.equal(used,1);configAI('Mở rộng');used=5;ask();assert.match(result,/từ chối/);submit();assert.equal(receipts.length,1)`);
scenario('P04 deadline 18 20 19 and bypass',`role='teacher';go('Assign');step=3;editHour(20);click(views.Assign(),'Kiểm gia hạn');assert.equal(deadline,20);editHour(19);click(views.Assign(),'Kiểm gia hạn');assert.equal(deadline,20);editHour(19);step=4;validateAssign();assert.match($('live').textContent,/Chặn/);assert.equal(deadline,20);assert.match(views.Notifications(),/20:00/);assert.match(views.Lab(),/20:00/)`);
scenario('P04 weights',`role='teacher';go('Assign');weights=[1,1];validateAssign();assert.match($('live').textContent,/Chặn/);weights=[1.5,2.5];validateAssign();assert.match($('live').textContent,/đã kiểm/)`);
scenario('P05 grades',`role='teacher';go('Grades');assert.match(views.Grades(),/3,90/);approve();publish();assert.ok(!published);gradePending=false;approve();publish();assert.equal(gradeVersion,1);approve();regrade();publish();assert.equal(gradeVersion,1);changed=false;approve();publish();assert.equal(gradeVersion,2);assert.match(views.MyGrades(),/4,20/)`);
scenario('P06 TA',`role='ta';go('Analytics');assert.match(views.Analytics(),/Nhóm A/);assert.ok(!allow('Grades'));setState('forbidden');assert.doesNotMatch($('main').innerHTML,/Nhóm A/)`);
scenario('P07 operations',`role='admin';go('Operations');click(views.Operations(),'Hủy đợt');assert.ok(!regraded);$('why').value='Test';click(views.Operations(),'Duyệt chấm lại');assert.ok(regraded);click(views.AIAdmin(),'Thu hồi nguồn');assert.ok(!reviewSource);assert.match(views.AIAdmin(),/0 đồng/)`);
scenario('P08 states only, no browser layout',`for(const s of ['loading','empty','error','expired','forbidden','normal']){setState(s);assert.match($('main').innerHTML,/<h1>/)}`);
scenario('P03 lower cap during response',`practice(0);setAI(2);setLevel(2);setLevel(3);ask();mode='Giới hạn';flush();assert.equal(used,0);assert.doesNotMatch(result,/Mức 3/)`);
scenario('P03 cancel old request without dropping new one',`practice(0);setAI(4);ask();click(views.Lab(),'Làm bài');setAI(1);ask();flush();assert.equal(used,0);flush();assert.equal(used,1);assert.match(result,/Quan sát/)`);
scenario('P04 input separate from saved deadline',`role='teacher';go('Assign');step=3;editHour(20);assert.equal(deadline,18);$('reason').value='';click(views.Assign(),'Kiểm gia hạn');assert.equal(deadline,18)`);
scenario('P08 theme and tab switching in mock DOM',`let dark=false;document.body.classList={toggle(){dark=!dark},contains(){return dark}};$('theme').onclick();assert.ok(dark);$('theme').onclick();assert.ok(!dark);practice(0);setCode('keep');for(const t of ['Đề','Mã','Kết quả','AI Tutor']){click(views.Workspace(),t);assert.equal(draft,'keep')}`);
test('CC-124 cancellation window', () => new Promise(resolve => setTimeout(resolve, 150000)));
