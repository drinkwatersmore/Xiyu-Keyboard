#pragma once
#include "core.hpp"
#include "kana.hpp"
namespace mitsu {
// One byte per kana to keep the prefix index small. ASCII keys for Z/E.
inline bool putKana(string& key,SV a){
    for(size_t i=0;i<a.size();i+=3){
        if(i+3>a.size())return false;
        int c=(a[i]&15)*4096+(a[i+1]&63)*64+(a[i+2]&63);
        if(c==0x30fc)key+=char(100);
        else if(c>=0x3041&&c<=0x3096)key+=char(c-0x3040);
        else return false;
    }
    return !a.empty();
}
class Wide {
    Mapping file;
    SV index,offsets,data;
    U count;
    SV row(U id)const{
        if(id>=count)throw std::runtime_error("out of bounds reading");
        size_t a=read<U>(offsets,4ULL*id),b=read<U>(offsets,4ULL*(id+1));
        if(b<=a||b>data.size())throw std::runtime_error("bad reading");
        return data.substr(a,b-a);
    }
    SV reading(U id)const{
        auto r=row(id);
        size_t n=Byte(r[0]);
        if(n<2||n>64||n+3>r.size())throw std::runtime_error("bad key length");
        return r.substr(1,n);
    }
public:
    char lang;
    explicit Wide(const string& path):file(path){
        auto v=file.view();constexpr size_t header=12+65537*4;
        if(v.size()<header||v.substr(0,4)!="MLX2"||SV("ZJE").find(v[4])==SV::npos)
            throw std::runtime_error("bad MLX2 header");
        lang=v[4];count=read<U>(v,8);
        size_t bytes=4ULL*(count+1ULL);
        if(!count||count>8000000||bytes>v.size()-header)throw std::runtime_error("bad MLX2 count");
        index=v.substr(12,header-12);offsets=v.substr(header,bytes);data=v.substr(header+bytes);
        if(read<U>(offsets,4ULL*count)!=data.size()||read<U>(index,65536*4)!=count)
            throw std::runtime_error("bad MLX2 file length");
    }
    template<class F>void each(U id,unsigned limit,F f)const{
        auto r=row(id-1);
        size_t pos=Byte(r[0])+1;
        unsigned n=read<uint16_t>(r,pos);pos+=2;
        for(unsigned i=0;i<std::min(limit,n);++i){
            unsigned q=read<Byte>(r,pos++),len=read<Byte>(r,pos++);
            if(!len||pos+len>r.size()||q>222)throw std::runtime_error("bad MLX2 entry");
            f(r.substr(pos,len),q*.05f,Byte(255));pos+=len;
        }
    }
    // Thoroughly validate imported files once, before making a mapping visible.
    void validate()const{
        SV prev;
        for(U id=0;id<count;id++){
            auto k=reading(id);U a=(Byte(k[0])*256+Byte(k[1]))*4;
            if(k<=prev||read<U>(index,a)>id||read<U>(index,a+4)<=id)throw std::runtime_error("bad MLX2 index");
            each(id+1,65535,[](SV t,float,Byte){
                if(t.find_first_of("\t\n\r\0",0,4)!=SV::npos)throw std::runtime_error("bad word");
            });
            prev=k;
        }
    }
    template<class F>void matches(SV s,size_t i,size_t frozen,F visit)const{
        string k;U lo=0,hi=0;
        for(size_t j=i;j<s.size() && k.size()<64;){
            if(lang=='J'){
                auto a=syllable(s,j);
                if(!putKana(k,a.text))break;
                j=a.end;
            }else{
                if(j>i && lang=='Z' && (s[j]==' ' || s[j]=='\'')){++j;continue;}
                if(!letter(s[j]))break;
                k+=s[j++];
            }
            if(k.size()<2||j<=frozen)continue;
            if(!hi){
                U p=(Byte(k[0])*256+Byte(k[1]))*4;
                lo=read<U>(index,p);hi=read<U>(index,p+4);
                if(lo>=hi||hi>count)break;
            }
            U b=hi;
            while(lo<b){
                U m=lo+(b-lo)/2;
                if(reading(m)<k)lo=m+1;else b=m;
            }
            if(lo==hi)break;
            SV r=reading(lo);
            if(!r.starts_with(k))break;
            if(r==k)visit(lo+1,j,lang);
        }
    }
};
}
