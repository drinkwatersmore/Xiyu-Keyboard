#pragma once
#include "kana.hpp"
#include <ctime>
#include <map>
#include <sstream>
namespace mitsu {
// MTH1 is a complete, expiring snapshot, never a stream of patches.
// All validation happens before the old table is swapped out.
class Trends {
    struct Item {string text;char lang;int level;};
    std::map<string,std::vector<Item>,std::less<>> rows;
    static long long number(SV s){
        if(s.empty()||s.size()>11||s.find_first_not_of("0123456789")!=SV::npos)
            throw std::invalid_argument("invalid trend number");
        return std::stoll(string(s));
    }
    static std::vector<string> fields(const string& row){
        std::vector<string> v;
        std::istringstream in(row);string s;
        while(std::getline(in,s,'\t'))v.push_back(s);
        return v;
    }
public:
    long long issue=0,expiry=0;
    unsigned count=0;
    static bool validText(SV t){
        if(t.empty()||t.size()>100||t.front()==' '||t.back()==' '||codePoints(t)>32)return false;
        for(size_t i=0;i<t.size();){
            Byte b=t[i];
            if(b<128){
                if(!letter(b)&&!(b>='0'&&b<='9')&&b!=' '&&b!='-')return false;
                ++i;continue;
            }
            if(i+3>t.size()||b<224||b>239||(t[i+1]&192)!=128||(t[i+2]&192)!=128)return false;
            int c=(b&15)*4096+(t[i+1]&63)*64+(t[i+2]&63);
            if(!((c>=0x3041&&c<=0x30ff)||(c>=0x3400&&c<=0x9fff)))return false;
            i+=3;
        }
        return true;
    }
    explicit Trends(SV snapshot={}){
        if(snapshot.empty())return;
        if(snapshot.size()>1048576)throw std::invalid_argument("large trend snapshot");
        std::istringstream in{string(snapshot)};string line;
        std::getline(in,line);auto h=fields(line);
        if(h.size()!=3||h[0]!="MTH1")throw std::invalid_argument("expected MTH1");
        issue=number(h[1]);expiry=number(h[2]);
        auto now=std::time(nullptr);
        if(issue>now+300||expiry<=now||expiry<=issue||expiry-issue>7*86400)
            throw std::invalid_argument("expired or future trend snapshot");
        while(std::getline(in,line)){
            if(line.empty())continue;
            if(line.size()>256||++count>10000)throw std::invalid_argument("large trend list");
            auto x=fields(line);
            if(x.size()!=4||x[0].size()!=1||SV("ZJE").find(x[0])==SV::npos||
               x[1].size()<3||x[1].size()>48||x[1].find_first_not_of("abcdefghijklmnopqrstuvwxyz-")!=string::npos||
               !validText(x[2])||number(x[3])>100)
                throw std::invalid_argument("invalid trend row");
            auto& list=rows[x[1]];
            if(list.size()>=8)throw std::invalid_argument("too many trend variants");
            list.push_back({x[2],x[0][0],int(number(x[3]))});
        }
        if(!count)throw std::invalid_argument("empty trend list");
    }
    template<class F> void matches(SV s,size_t start,size_t frozen,bool complete,F visit)const{
        if(rows.empty()||s.size()-start<3)return;
        auto key=s.substr(start,std::min<size_t>(48,s.size()-start));
        for(size_t j=3;j<=key.size();++j){
            if(!letter(key[j-1])&&key[j-1]!='-')break;
            SV k=key.substr(0,j);
            auto it=rows.lower_bound(k);
            if(it==rows.end()||!it->first.starts_with(k))break;
            if(start+j<=frozen)continue;
            if(it->first==k){
                for(auto& t:it->second)visit(start+j,t.lang,t.text,9.2f+.011f*t.level,false);
                ++it;
            }
            if(complete&&!start&&j==s.size()&&j>=4){
                unsigned n=0;
                for(;it!=rows.end()&&it->first.starts_with(k)&&n<10;++it,++n)
                    for(auto& t:it->second)visit(j,t.lang,t.text,7.4f+.009f*t.level,true);
            }
        }
    }
};
}
