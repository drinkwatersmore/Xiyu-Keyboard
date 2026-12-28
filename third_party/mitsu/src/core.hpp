#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <stdexcept>
#include <string>
#include <string_view>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>
namespace mitsu {
using std::string;
using SV=std::string_view;
using U=uint32_t;
using Byte=uint8_t;
inline bool letter(char c){return (c>='a'&&c<='z')||(c>='A'&&c<='Z');}
inline string lower(SV s){
    string a(s);for(char& c:a)if(c>='A'&&c<='Z')c+=32;
    return a;
}
inline size_t next(SV s,size_t i){
    ++i;while(i<s.size() && (Byte(s[i])&192)==128)++i;
    return i;
}
inline unsigned codePoints(SV s){
    unsigned n=0;
    for(Byte c:s)n+=(c&192)!=128;
    return n;
}
inline size_t offsetOf(SV s,unsigned count){
    size_t i=0;
    for(unsigned j=0;j<count;++j){
        if(i>=s.size())throw std::out_of_range("invalid code point offset");
        i=next(s,i);
    }
    return i;
}
inline SV tail(SV s,size_t n=160){
    if(s.size()<=n)return s;
    size_t i=s.size()-n;
    while(i<s.size() && (Byte(s[i])&192)==128)++i;
    return s.substr(i);
}
inline string kanaShift(SV s,bool katakana){
    string result;
    for(size_t i=0;i<s.size();){
        size_t j=next(s,i);
        if(j-i==3){
            int cp=(s[i]&15)*4096+(s[i+1]&63)*64+(s[i+2]&63);
            if(katakana&&cp>=0x3041&&cp<=0x3096)cp+=96;
            if(!katakana&&cp>=0x30a1&&cp<=0x30f6)cp-=96;
            result+=char(224|(cp>>12));result+=char(128|((cp>>6)&63));result+=char(128|(cp&63));
        }else result+=s.substr(i,j-i);
        i=j;
    }
    return result;
}
class Mapping {
    const char* ptr=nullptr;
    size_t n=0;
public:
    explicit Mapping(const string& path){
        int fd=open(path.c_str(),O_RDONLY|O_CLOEXEC);
        if(fd<0)throw std::runtime_error("missing asset "+path);
        struct stat st{};
        if(fstat(fd,&st)==0&&st.st_size>0&&st.st_size<512*1024*1024){
            n=st.st_size;ptr=static_cast<const char*>(mmap(nullptr,n,PROT_READ,MAP_PRIVATE,fd,0));
        }
        close(fd);
        if(!ptr || ptr==MAP_FAILED)throw std::runtime_error("cannot map "+path);
    }
    Mapping(const Mapping&)=delete;
    ~Mapping(){munmap(const_cast<char*>(ptr),n);}
    SV view()const{return {ptr,n};}
};
template<class T>T read(SV s,size_t i){
    if(i>s.size()||s.size()-i<sizeof(T))throw std::runtime_error("invalid asset");
    T v;std::memcpy(&v,s.data()+i,sizeof(T));return v;
}
struct Node {U first,hit;uint16_t count;Byte children,label;};
struct Hit {U offset;Byte len,score,tag,reserved;};
static_assert(sizeof(Node)==12 && sizeof(Hit)==8);
struct Lexicon{
    Mapping file;
    SV nodes,hits,pool;
    explicit Lexicon(const string& path):file(path){
        auto v=file.view();
        if(v.substr(0,4)!="MLX1")throw std::runtime_error("lexicon version");
        size_t a=read<U>(v,4)*12ULL,b=read<U>(v,8)*8ULL;
        if(!a||16+a+b+read<U>(v,12)!=v.size())throw std::runtime_error("lexicon size");
        nodes=v.substr(16,a);hits=v.substr(16+a,b);pool=v.substr(16+a+b);
    }
    Node at(U i)const{return read<Node>(nodes,size_t(i)*12);}
    U step(U i,Byte label)const{
        auto n=at(i);
        U lo=n.first,hi=lo+n.children;
        while(lo<hi){
            U mid=lo+(hi-lo)/2;
            Byte b=at(mid).label;
            if(b==label)return mid;
            if(b<label)lo=mid+1;else hi=mid;
        }
        return 0;
    }
    U walk(U i,SV part)const{
        for(Byte b:part)if(!(i=step(i,b)))break;
        return i;
    }
    template<class F>void each(U i,unsigned limit,F f)const{
        if(!i)return;
        auto n=at(i);
        for(unsigned k=0;k<n.count && k<limit;k++){
            auto h=read<Hit>(hits,8ULL*(n.hit+k));
            f(pool.substr(h.offset,h.len),h.score*.05f,h.tag);
        }
    }
};
}
