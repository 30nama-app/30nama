// Profiles keep to themselves: runs the TV app's data code in plain Node, without a browser.
const fs=require('fs'),path=require('path'),vm=require('vm'),assert=require('assert');
let hearts=[];const mem={},sent=[],js=path.join(__dirname,'..','tizen-app','js');
const localStorage={getItem:k=>k in mem?mem[k]:null,setItem:(k,v)=>{mem[k]=String(v);},removeItem:k=>{delete mem[k];},key:i=>Object.keys(mem)[i],get length(){return Object.keys(mem).length;}};
const node=()=>({style:{},classList:{add(){},remove(){},toggle(){}},appendChild(){}});
const box={localStorage,console,setTimeout:(f,ms)=>ms>1000?0:setTimeout(f,ms),clearTimeout,Promise,location:{hostname:'tv',pathname:'/',port:''},document:{hidden:false,documentElement:{},addEventListener(){},getElementById:node,createElement:node},
 fetch:(url,o)=>{const action=url.split('/').pop();sent.push(action+' '+(o&&o.body||''));
  const add=action==='user_list'&&/group=favorite/.test(o.body)&&/post_id=(\d+)/.exec(o.body);if(add)hearts=hearts.includes(+add[1])?hearts.filter(x=>x!==+add[1]):hearts.concat(+add[1]);
  const result=action==='user_mylist'?{watchlist:{post:[7]},favorite:{post:hearts}}:action==='stream'?{continue_watching:{file_id:'9',time:50,duration:100}}:{ok:1};
  return Promise.resolve({ok:true,status:200,headers:{get:()=>null},text:()=>Promise.resolve(JSON.stringify({success:true,result}))});}};
box.window=box;vm.createContext(box);
for(const f of ['config','profiles','i18n','api','progress','catalogue','discover'])vm.runInContext(fs.readFileSync(path.join(js,f+'.js'),'utf8'),box,{filename:f});
const N=box.N,post=id=>({id,title:{english:'T'+id},options:{},genre:[{slug:'drama',name:'Drama'}],image:{}});
N.api.host=N.config.fallbackHosts[0].host;N.player={open:false};
const plain=x=>JSON.parse(JSON.stringify(x)),P=N.profiles;
(async()=>{
 N.setSession({user_session:'t'});P.save('','Early','#111');N.setSession({user_session:'t',user_id:5,user_name:'Main'});
 assert.equal(P.current().name,'Early','a name saved before the account number was known moves along');
 assert.equal(P.open(),true,'asks the first time');P.use('');assert.equal(P.open(),false,'one profile: does not ask again');
 N.taste.rate(post(1),1);N.progress.save(1,{info:{file_id:3}},40,100,post(1));N.wp.keep({post_id:1,file_id:3,time:40,duration:100},{},post(1));N.store.set('recentSearches',['main']);
 await N.lib.ready();assert(N.lib.has('watchlist',7));
 P.save(undefined,'Sara','#222');const id=P.all()[1].id;P.use(id);assert.equal(P.open(),true,'two profiles: asks');assert.equal(P.id,id);
 sent.length=0;
 assert.equal(N.taste.rating(1),0);assert.equal(N.progress.history(1).total,0);assert.equal(N.wp.cw([],[]).posts.length,0);assert.deepEqual(plain(N.store.get('recentSearches',[])),[]);
 await N.lib.ready();assert(!N.lib.has('watchlist',7));
 await N.lib.toggle('favorite',2,post(2));assert(N.lib.has('favorite',2));assert.equal((await N.lib.list('favorite',1)).posts[0].id,2);
 N.taste.rate(post(2),1);N.wp.keep({post_id:2,file_id:4,time:10,duration:100},{},post(2));assert.equal(N.wp.cw([],[]).posts[0].id,2);
 assert.equal(N.wp.pick(2,{file_id:'9',time:50,duration:100}).file_id,'4','the account position is ignored');
 N.ui=N.ui||{};N.progress.save(2,{info:{file_id:4}},10,100,post(2));N.progress.save(4,{info:{file_id:6}},10,100,post(4));N.taste.setWatched(post(4),true);assert.equal(N.progress.history(1).total,2);
 await N.wp.dismiss(2);assert.equal(N.wp.cw([],[]).posts.length,0);assert.equal(N.wp.started().length,0);
 await N.wp.dismiss(4);assert.deepEqual(plain(N.progress.history(1).posts.map(p=>p.id)),[4],'removed: as if never played, but a watched title stays in History');assert.equal(N.progress.get(4),null);assert.equal(N.taste.rating(2),1,'the rating stays');
 N.taste.setWatched(post(4),false);N.progress.forget(4);
 const eps=[1,2,3].map(n=>({info:{file_id:n,season:1,episode:n}})),show=Object.assign(post(3),{options:{is_series:true}}),at=(n,t)=>N.progress.pick(3,{file_id:n,time:t,duration:100},eps,show);
 assert.deepEqual([at(1,50).idx,at(1,50).time],[0,50]);assert.deepEqual([at(1,97).idx,at(1,97).time],[1,0],'a finished episode leads to the next one');assert.equal(at(3,97),null,'nothing after the last one');
 { // every episode has its own place and mark; what was played last is what goes on
  const show=Object.assign(post(30),{options:{is_series:true}}),it=(s,e)=>({info:{season:s,episode:e}}),all=[it(1,1),it(1,2),it(2,'5'),it(2,'6,7'),it(5,5)],W=N.progress,pick=x=>{const r=W.pick(30,null,all,show,x);return r&&[r.idx,r.time];},see=i=>{const r=W.look(30)(all[i]);return r&&[r.time,r.done];};
  W.save(30,all[4],300,1000,show);W.save(30,all[1],990,1000,show);assert.deepEqual(pick(),[2,0]);W.save(30,all[2],400,1000,show);
  assert.deepEqual([see(0),see(1),see(2),see(4)],[null,[990,true],[400,false],[300,false]]);assert.deepEqual(pick(),[2,400],'an earlier episode played later goes on');
  assert.deepEqual([W.place(30,all[1]),W.place(30,all[4])],[0,300]);assert.deepEqual(pick({s:5,e:5}),[4,300],'an episode a phone asks for goes on where it was left');
  W.save(30,all[1],20,1000,show);assert.deepEqual(see(1),[20,true],'started again, it stays watched');W.save(30,all[2],400,1000,show);
  W.setEpisode(30,all[2],true);assert.deepEqual(pick(),[3,0],'marked by hand: on to the next one');W.setEpisode(30,all[1],false);assert.deepEqual(see(1),[0,false]);
  assert.equal(W.epKey('Season 2','6, 7'),'2x6–7');W.forget(30);assert.deepEqual(see(4),[300,false],'marks stay when it leaves Continue watching');
 }
 { // Continue watching never loses a title that 30nama did not answer about, or whose last position it never got
  P.use('');const ids=(a,b)=>plain(N.wp.cw(a,b).posts.map(p=>p.id)),put=(srv,t)=>{N.store.set('wpServer',{});N.store.set('wpLocal',{});N.wp.observe(9,{file_id:'5',time:srv,duration:1000});N.wp.keep({post_id:9,file_id:'5',time:t,duration:1000},{},post(9));};
  put(100,600);assert.deepEqual(ids(null),[9],'no answer');assert.deepEqual(ids([],[]),[9],'the last position never arrived');
  put(590,600);assert.deepEqual(ids(null),[9]);assert.deepEqual(ids([],[]),[],'removed or finished on another device');
  N.store.set('wpServer',{});N.store.set('wpLocal',{});P.use(id);
 }
 N.player.last={post_id:2};P.use('');assert.equal(N.player.last,null,'the position of the person before is forgotten');P.use(id);
 assert.deepEqual(sent,[],'nothing about this profile was sent');
 N.setSession({user_session:'t2',user_id:5});assert.equal(P.id,id);assert.equal(N.taste.rating(2),1,'a renewed session keeps the profile');
 P.use('');assert.equal(N.taste.rating(1),1);assert.equal(N.taste.rating(2),0);
 await N.lib.ready();assert(N.lib.has('watchlist',7)&&!N.lib.has('favorite',2));
 await N.lib.toggle('favorite',8,post(8));assert(sent.some(s=>/^user_list .*post_id=8/.test(s)),'the first profile still uses 30nama');
 P.use(id);await N.logout();assert.equal(P.id,'');N.setSession({user_session:'x',user_id:6});assert.equal(P.all().length,1,'another account sees none of them');
 // one opinion per title; love is also 30nama's own Favorites list, where the same call adds and removes
 const asked=()=>sent.filter(s=>/^user_list .*post_id=9/.test(s)).length;
 await N.taste.judge(post(9),'love');assert(N.lib.has('favorite',9));assert.equal(N.taste.opinion(9),'love');assert.equal(asked(),1);
 await N.taste.judge(post(9),'like');assert(!N.lib.has('favorite',9));assert.equal(N.taste.opinion(9),'like');assert.equal(asked(),2);
 await N.taste.judge(post(9),'nope');assert.equal(asked(),2);assert.equal(N.taste.hidden(post(9)),'','a dislike does not hide');assert(N.taste.unwanted(post(9)));
 N.taste.hideTitle(post(9),true);N.taste.hideTitle(post(11),true);assert.equal(N.taste.hidden(post(9)),'title');assert.equal(N.taste.opinion(9),'nope','hiding keeps the opinion');assert.equal(N.taste.opinion(11),'','and says none');assert.equal(N.taste.hiddenList().length,2);
 N.taste.hideTitle(post(9),false);N.taste.hideTitle(post(11),false);assert.equal(N.taste.hidden(post(9)),'');assert.equal(N.taste.hiddenList().length,0);
 N.taste.judge(post(9),'love');await N.taste.judge(post(9),'');assert(!N.lib.has('favorite',9),'quick changes end at the last one');assert.equal(N.taste.opinion(9),'');
 assert.equal(N.taste.opinionOf({r:1,f:1}),'love');
 hearts=[9];await N.taste.judge(post(9),'love');assert.deepEqual(hearts,[9],'loved on a phone meanwhile: stays in, not taken out');await N.taste.judge(post(9),'');assert.deepEqual(hearts,[]);
 await N.logout();N.setSession({user_session:'t3',user_id:5});assert.equal(P.all().length,2);P.use(id);assert.equal(N.taste.rating(2),1,'signing in again brings them back');
 P.remove(id);assert.equal(P.id,'');assert(!Object.keys(mem).some(k=>k.startsWith('n30.p.')),'a deleted profile leaves nothing');
 console.log('Profiles: pass');process.exit(0);
})().catch(e=>{console.error(e);process.exit(1);});
