// Profiles keep to themselves: runs the TV app's data code in plain Node, without a browser.
const fs=require('fs'),path=require('path'),vm=require('vm'),assert=require('assert');
const mem={},sent=[],js=path.join(__dirname,'..','tizen-app','js');
const localStorage={getItem:k=>k in mem?mem[k]:null,setItem:(k,v)=>{mem[k]=String(v);},removeItem:k=>{delete mem[k];},key:i=>Object.keys(mem)[i],get length(){return Object.keys(mem).length;}};
const node=()=>({style:{},classList:{add(){},remove(){},toggle(){}},appendChild(){}});
const box={localStorage,console,setTimeout:(f,ms)=>ms>1000?0:setTimeout(f,ms),clearTimeout,Promise,location:{hostname:'tv',pathname:'/',port:''},document:{hidden:false,documentElement:{},addEventListener(){},getElementById:node,createElement:node},
 fetch:(url,o)=>{const action=url.split('/').pop();sent.push(action+' '+(o&&o.body||''));
  const result=action==='user_mylist'?{watchlist:{post:[7]},favorite:{post:[]}}:action==='stream'?{continue_watching:{file_id:'9',time:50,duration:100}}:{ok:1};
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
 await N.wp.dismiss(2);assert.equal(N.wp.cw([],[]).posts.length,0);
 const eps=[1,2,3].map(n=>({info:{file_id:n,season:1,episode:n}})),show=Object.assign(post(3),{options:{is_series:true}}),at=(n,t)=>N.progress.pick(3,{file_id:n,time:t,duration:100},eps,show);
 assert.deepEqual([at(1,50).idx,at(1,50).time],[0,50]);assert.deepEqual([at(1,97).idx,at(1,97).time],[1,0],'a finished episode leads to the next one');assert.equal(at(3,97),null,'nothing after the last one');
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
 await N.logout();N.setSession({user_session:'t3',user_id:5});assert.equal(P.all().length,2);P.use(id);assert.equal(N.taste.rating(2),1,'signing in again brings them back');
 P.remove(id);assert.equal(P.id,'');assert(!Object.keys(mem).some(k=>k.startsWith('n30.p.')),'a deleted profile leaves nothing');
 console.log('Profiles: pass');process.exit(0);
})().catch(e=>{console.error(e);process.exit(1);});
