const fs=require('fs');
const [small,model,dest]=process.argv.slice(2);
function read(fd,start,n){
 const b=Buffer.alloc(n);
 if(fs.readSync(fd,b,0,n,start)!==n)throw Error('short file');
 return b
}
const output=fs.openSync(dest,'w'),block=Buffer.alloc(1<<22);
let offset=0,entries=0,dirs=[];
for(const name of [small,model]){
 const fd=fs.openSync(name,'r'),size=fs.fstatSync(fd).size,tail=read(fd,size-22,22);
 if(tail.readUInt32LE()!==0x06054b50)throw Error('bad zip');
 const start=tail.readUInt32LE(16),dir=read(fd,start,tail.readUInt32LE(12));
 for(let i=0;i<dir.length;){
  if(dir.readUInt32LE(i)!==0x02014b50)throw Error('bad record');
  dir.writeUInt32LE(dir.readUInt32LE(i+42)+offset,i+42);
  i+=46+dir.readUInt16LE(i+28)+dir.readUInt16LE(i+30)+dir.readUInt16LE(i+32);entries++
 }
 for(let p=0;p<start;){let n=fs.readSync(fd,block,0,Math.min(start-p,block.length),p);if(!n||fs.writeSync(output,block,0,n)!==n)throw Error('short write');p+=n}
 fs.closeSync(fd);dirs.push(dir);offset+=start
}
let d=Buffer.concat(dirs),t=Buffer.alloc(22);t.writeUInt32LE(0x06054b50);t.writeUInt16LE(entries,8);t.writeUInt16LE(entries,10);t.writeUInt32LE(d.length,12);t.writeUInt32LE(offset,16);
fs.writeSync(output,d);fs.writeSync(output,t);fs.closeSync(output);
