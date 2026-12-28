/**
 * [INPUT]: MLX 衍生搭配表和光标两侧文本。
 * [OUTPUT]: 按词面查询方向和距离加权的证据。
 * [POS]: 仅供宿主重排使用，不产生候选。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#pragma once
#include "core.hpp"
namespace mitsu {
/** 只读定长记录。词面和线索各占四字节。 */
class PairTable {
    Mapping file;
    SV rows;
    /** 与生成器共用 FNV-1a。 */
    static U hash(SV s,U h=2166136261u){
        for(Byte c:s)h=(h^c)*16777619u;
        return h;
    }
public:
    using Cues=std::vector<std::pair<U,float>>;
    explicit PairTable(const string& path):file(path),rows(file.view()){
        if(!rows.starts_with("MCP1")||rows.size()%9!=4)throw std::runtime_error("invalid pairs");
        rows.remove_prefix(4);
    }
    /** 复合词须紧邻。模板搭配允许向外搜索六字。 */
    static Cues cues(SV left,SV right){
        Cues out;out.reserve(64);
        for(bool after:{false,true}){
            SV s=after?right.substr(0,48):tail(left,48);
            size_t p[49]={},n=0;
            while(p[n]<s.size()){p[n+1]=next(s,p[n]);++n;}
            for(size_t i=0;i<n&&i<7;i++)for(size_t j=1;j<=4&&i+j<=n;j++){
                size_t a=after?i:n-i-j;
                auto part=s.substr(p[a],p[a+j]-p[a]);
                // 单个假名常为助词或词尾，不能独立确定词义。
                if(j==1&&part.size()==3&&Byte(part[0])==0xe3&&
                   (Byte(part[1])==0x81||Byte(part[1])==0x82||Byte(part[1])==0x83))continue;
                if(!i)out.emplace_back(hash(part,hash(after?"+":"-")),j==1?.76f:1.f);
                out.emplace_back(hash(part,hash(after?">":"<")),1.f/(1+.24f*i));
            }
        }
        std::sort(out.begin(),out.end());
        return out;
    }
    /** 二分定位词面，合并排序后的线索。 */
    float score(SV word,const Cues& x)const{
        U w=hash(word);size_t lo=0,hi=rows.size()/9;
        while(lo<hi){
            size_t mid=(lo+hi)/2;
            if(read<U>(rows,mid*9)<w)lo=mid+1;else hi=mid;
        }
        float best=0;size_t i=0;
        for(size_t p=lo*9;p<rows.size()&&read<U>(rows,p)==w;p+=9){
            U c=read<U>(rows,p+4);
            while(i<x.size()&&x[i].first<c)++i;
            while(i<x.size()&&x[i].first==c)
                best=std::max(best,x[i++].second*Byte(rows[p+8])*(3.f/255));
        }
        return best;
    }
};
}
