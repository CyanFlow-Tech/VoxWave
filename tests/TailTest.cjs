// node tests/TailTest.cjs
const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const js=fs.readFileSync(require.resolve('../app/assets/studio.js'),'utf8');
const tail=vm.runInNewContext(js.slice(js.indexOf('function tail('),js.indexOf('function cue('))+';tail');
const down='arrow-down-right',up='arrow-up-right',flat='arrow-right';
const repeat=(n,v)=>Array(n).fill(v),ramp=(n,a,b)=>Array.from({length:n},(_,i)=>Math.round(a+(b-a)*i/(n-1)));
function check(label,hz,want,step=10,opacity){
 for(const head of [[],repeat(30,80),repeat(30,280)]){
  const p={pitch:head.concat(hz),pitchStep:step===20?undefined:step,
    pitchOpacity:opacity&&repeat(head.length,100).concat(opacity)};
  assert.equal(tail(p,head.length*step,p.pitch.length*step),want,label);
 }
}
// Ryan: a 50 ms untracked transition, then a quiet low ending past the CTC boundary.
const pool=[...repeat(8,0),126,126,129,133,138,142,144,147,149,150,151,149,146,140,...repeat(5,0),84,82,81,81,86,83,83];
check('pool',pool,down,10,[...repeat(8,0),66,82,90,94,...repeat(10,100),...repeat(5,0),100,93,79,58,44,40,26]);
check('level',repeat(16,145),flat);
check('rising',ramp(22,100,146),up);
check('falling',ramp(22,146,100),down);
check('rise then fall',[...ramp(14,100,145),...ramp(12,145,110)],down);
check('fall then rise',[...ramp(14,140,99),...ramp(12,99,127)],up);
check('old 20ms',ramp(9,129,93),down,20);
check('old 20ms rising',ramp(9,96,145),up,20);
check('quiet rebound',[...ramp(18,155,110),...repeat(6,164)],down,10,[...repeat(18,100),...repeat(6,22)]);
check('isolated glitch',[...repeat(18,110),220],flat);
check('suspect octave',[...repeat(16,165),...repeat(5,82)],'');
check('different syllables',[...repeat(18,220),...repeat(10,0),...repeat(12,137)],flat);
check('insufficient voicing',[...repeat(18,220),...repeat(10,0),...repeat(5,137)],'');
check('unvoiced',repeat(40,0),'');
check('short final word',repeat(9,107),'');
console.log('Tail tests passed');
