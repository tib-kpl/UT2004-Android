/*=============================================================================
	ServerBrowser.cpp: the server list for the Android console menu.

	The official browser is an UnrealScript page made for a mouse. The console menu draws its own list, so this
	asks the same two questions the engine's MasterServerClient / ServerQueryClient ask, from a worker thread:
	  Internet: the master servers (TCP, 4-byte length + payload, the CD key challenge, then the query), then a
	            UDP ping of every server it names (name, map, players and the round trip).
	  LAN:      the same UDP ping, broadcast.
	The rows go to Java as text (nativeBrowseRows). Nothing here touches the script side.
=============================================================================*/

#if defined(__ANDROID__)

#include "SDL2Drv.h"

#include <jni.h>
#include <pthread.h>
#include <mutex>
#include <string>
#include <vector>
#include <algorithm>
#include <sys/socket.h>
#include <sys/time.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <unistd.h>
#include <poll.h>
#include <fcntl.h>
#include <errno.h>
#include <ifaddrs.h>
#include <net/if.h>

namespace
{
struct FBrowseRow
{
	std::string Name, Map, Game, Ip;
	int Players, Max, Ping, Port, QueryPort, Flags;
	bool Replied;
};

std::mutex				GBrowseLock;
std::vector<FBrowseRow>	GBrowseRows;
std::string				GBrowseState = "idle";		// idle | run | done | error
std::string				GBrowseDetail;
int						GBrowseGen = 0;

const char* GMasters[] =
{
	"ut2004master.333networks.com", "master.noccer.de", "ut2004master.errorist.eu",
	"ut2004master.gonespy.com", "master.frag-net.com",
};
const int MasterPort = 28902;

double Now()
{
	struct timespec T;
	clock_gettime( CLOCK_MONOTONIC, &T );
	return T.tv_sec + T.tv_nsec * 1e-9;
}

// A name as UTF-8 for Java (the engine's text is Latin-1; UT's colour codes, ESC + 3 bytes, are dropped).
bool ValidUtf8( const char* P )
{
	while( *P )
	{
		unsigned C = (unsigned char)*P++;
		int More = C < 0x80 ? 0 : ( C >> 5 ) == 6 ? 1 : ( C >> 4 ) == 14 ? 2 : ( C >> 3 ) == 30 ? 3 : -1;
		if( More < 0 ) return false;
		while( More-- ) { if( ( (unsigned char)*P++ & 0xC0 ) != 0x80 ) return false; }
	}
	return true;
}

// Servers send UTF-8 (or Latin-1 when old); either way Java gets valid UTF-8.
std::string Utf8( const FString& S )
{
	std::string Raw;
	const TCHAR* P = *S;
	for( ; *P; P++ )
	{
		unsigned C = (unsigned char)*P;
		if( C == 0x1B ) { for( int k = 0; k < 3 && P[1]; k++ ) P++; continue; }
		if( C < 0x20 ) continue;
		Raw += (char)C;
	}
	if( ValidUtf8( Raw.c_str() ) ) return Raw;
	std::string Out;
	for( unsigned char C : Raw )
	{
		if( C < 0x80 ) Out += (char)C;
		else { Out += (char)(0xC0 | (C >> 6)); Out += (char)(0x80 | (C & 0x3F)); }
	}
	return Out;
}

bool Current( int Gen )
{
	std::lock_guard<std::mutex> L( GBrowseLock );
	return GBrowseGen == Gen;
}

void SetState( int Gen, const char* State, const std::string& Detail )
{
	std::lock_guard<std::mutex> L( GBrowseLock );
	if( GBrowseGen != Gen ) return;
	GBrowseState = State;
	GBrowseDetail = Detail;
}

// ---- TCP to a master server --------------------------------------------------------------------------------

bool WaitFd( int Fd, short Events, int Ms )
{
	struct pollfd P = { Fd, Events, 0 };
	return poll( &P, 1, Ms ) > 0 && ( P.revents & Events );
}

bool ReadAll( int Fd, BYTE* Out, int Count, int Ms )
{
	double End = Now() + Ms / 1000.0;
	while( Count > 0 )
	{
		int Left = (int)( ( End - Now() ) * 1000 );
		if( Left <= 0 || !WaitFd( Fd, POLLIN, Left ) ) return false;
		int N = (int)recv( Fd, Out, Count, 0 );
		if( N <= 0 ) return false;
		Out += N; Count -= N;
	}
	return true;
}

bool RecvPacket( int Fd, TArray<BYTE>& Out, int Ms )
{
	INT Len = 0;
	if( !ReadAll( Fd, (BYTE*)&Len, 4, Ms ) ) return false;
	Len = INTEL_ORDER32( Len );
	if( Len < 0 || Len > 4 * 1024 * 1024 ) return false;
	Out.Empty();
	if( Len == 0 ) return true;
	Out.Add( Len );
	return ReadAll( Fd, &Out(0), Len, Ms );
}

bool SendPacket( int Fd, FBufferArchive& Ar )
{
	INT Len = INTEL_ORDER32( Ar.Num() );
	std::string Data( (const char*)&Len, 4 );
	if( Ar.Num() ) Data.append( (const char*)&Ar(0), Ar.Num() );
	size_t Sent = 0;
	while( Sent < Data.size() )
	{
		if( !WaitFd( Fd, POLLOUT, 5000 ) ) return false;
		ssize_t N = send( Fd, Data.data() + Sent, Data.size() - Sent, MSG_NOSIGNAL );
		if( N <= 0 ) return false;
		Sent += N;
	}
	return true;
}

int Connect( const char* Host, int Port )
{
	struct addrinfo Hints = {}, *Res = NULL;
	Hints.ai_family = AF_INET;
	Hints.ai_socktype = SOCK_STREAM;
	char PortText[16];
	snprintf( PortText, sizeof(PortText), "%d", Port );
	if( getaddrinfo( Host, PortText, &Hints, &Res ) != 0 || !Res ) return -1;
	int Fd = socket( Res->ai_family, Res->ai_socktype, 0 );
	if( Fd >= 0 )
	{
		fcntl( Fd, F_SETFL, fcntl( Fd, F_GETFL, 0 ) | O_NONBLOCK );
		int R = connect( Fd, Res->ai_addr, Res->ai_addrlen );
		if( R < 0 && ( errno != EINPROGRESS || !WaitFd( Fd, POLLOUT, 5000 ) ) ) { close( Fd ); Fd = -1; }
		else
		{
			int Err = 0; socklen_t L = sizeof(Err);
			getsockopt( Fd, SOL_SOCKET, SO_ERROR, &Err, &L );
			if( Err ) { close( Fd ); Fd = -1; }
		}
	}
	freeaddrinfo( Res );
	return Fd;
}

// One master server: the same dialogue as FMasterServerClientLink. Returns the servers it names (no ping yet).
bool QueryMaster( const char* Host, std::vector<FBrowseRow>& Rows, std::string& Why )
{
	int Fd = Connect( Host, MasterPort );
	if( Fd < 0 ) { Why = "connexion impossible"; return false; }
	bool Ok = false;
	do
	{
		TArray<BYTE> In;
		FString Challenge;
		if( !RecvPacket( Fd, In, 6000 ) ) { Why = "pas de réponse"; break; }
		{ FBufferReader R( In ); R << Challenge; }

		{
			FBufferArchive Ar;
			FString Hash = GetCDKeyHash(), Response = GetCDKeyResponse( *Challenge ), ClientType = TEXT("UT2K4CLIENT");
			INT Version = ENGINE_VERSION;
			BYTE Platform = GRunningOS;
			FString Language = UObject::GetLanguage();
			Ar << Hash << Response << ClientType << Version << Platform << Language;
			INT CPUSpeed = appRound( 0.00000001 / GSecondsPerCycle ), Gpu = GGPUDeviceID, Vendor = GGPUVendorID;
			BYTE CPUType = GRunningCPU;
			Ar << Gpu << Vendor << CPUSpeed << CPUType;
			if( !SendPacket( Fd, Ar ) ) { Why = "envoi"; break; }
		}

		if( !RecvPacket( Fd, In, 6000 ) ) { Why = "pas d'approbation"; break; }
		{
			FBufferReader R( In );
			FString Result;
			R << Result;
			if( Result != TEXT("APPROVED") ) { Why = std::string( "refusé : " ) + Utf8( Result ); break; }
			INT ModRevLevel;
			R << ModRevLevel;
		}
		{
			FBufferArchive Ar;
			FString Md5;
			for( INT i = 0; i < 16; i++ ) Md5 += FString::Printf( TEXT("%02x"), GMD5[i] );
			Ar << Md5;
			if( !SendPacket( Fd, Ar ) ) { Why = "envoi"; break; }
		}
		if( !RecvPacket( Fd, In, 6000 ) ) { Why = "pas de vérification"; break; }
		{
			FBufferReader R( In );
			FString Result;
			R << Result;
			if( Result != TEXT("VERIFIED") ) { Why = std::string( "non vérifié : " ) + Utf8( Result ); break; }
		}
		{
			FBufferArchive Ar;
			BYTE QueryType = 0;		// CTM_Query
			BYTE NoFilters = 0;		// an empty array: every server
			Ar << QueryType << NoFilters;
			if( !SendPacket( Fd, Ar ) ) { Why = "envoi"; break; }
		}
		if( !RecvPacket( Fd, In, 10000 ) ) { Why = "pas de liste"; break; }
		INT Count = 0;
		BYTE Compressed = 0;
		{ FBufferReader R( In ); R << Count << Compressed; }
		for( INT n = 0; n < Count; n++ )
		{
			if( !RecvPacket( Fd, In, 10000 ) ) break;
			FBufferReader R( In );
			FBrowseRow Row = {};
			if( Compressed )
			{
				DWORD IP; _WORD Port, QueryPort; BYTE Cur, Max; FString Skill, Name, Map, Game; INT Flags = 0;
				R << IP << Port << QueryPort << Name << Map << Game << Cur << Max << Flags << Skill;
				if( R.IsError() ) continue;
				IP = ntohl( INTEL_ORDER32( IP ) );
				char Text[32];
				snprintf( Text, sizeof(Text), "%u.%u.%u.%u", IP >> 24, ( IP >> 16 ) & 255, ( IP >> 8 ) & 255, IP & 255 );
				Row.Ip = Text; Row.Port = Port; Row.QueryPort = QueryPort;
				Row.Name = Utf8( Name ); Row.Map = Utf8( Map ); Row.Game = Utf8( Game );
				Row.Players = Cur; Row.Max = Max; Row.Flags = Flags;
			}
			else
			{
				FServerResponseLine S;
				appMemzero( &S, sizeof(S) );
				R << S;
				if( R.IsError() ) continue;
				Row.Ip = Utf8( S.IP ); Row.Port = S.Port; Row.QueryPort = S.QueryPort;
				Row.Name = Utf8( S.ServerName ); Row.Map = Utf8( S.MapName ); Row.Game = Utf8( S.GameType );
				Row.Players = S.CurrentPlayers; Row.Max = S.MaxPlayers; Row.Flags = S.Flags;
			}
			Row.Ping = 9999;
			Rows.push_back( Row );
		}
		Ok = !Rows.empty();
		if( !Ok ) Why = "liste vide";
	} while( 0 );
	close( Fd );
	return Ok;
}

// ---- UDP: ping + info ------------------------------------------------------------------------------------

void Publish( int Gen, const FBrowseRow& Row )
{
	std::lock_guard<std::mutex> L( GBrowseLock );
	if( GBrowseGen != Gen ) return;
	for( FBrowseRow& R : GBrowseRows )
		if( R.Ip == Row.Ip && R.QueryPort == Row.QueryPort ) { R = Row; return; }
	GBrowseRows.push_back( Row );
}

// The game types of the stock game: the official browser lists only those by default ("standard servers only").
bool IsStock( const std::string& G )
{
	static const char* Names[] = { "xDeathMatch", "xTeamGame", "xCTFGame", "xBombingRun", "xDoubleDom", "xLastManStandingGame",
		"xMutantGame", "ASGameInfo", "Invasion", "xVehicleCTFGame", "ONSOnslaughtGame" };
	for( const char* N : Names ) if( G == N ) return true;
	return G.compare( 0, 3, "ONS" ) == 0;
}

// Sends the ping to every target (ip:port, or broadcast), then collects replies for WaitSec.
void PingAll( int Gen, const std::vector<sockaddr_in>& Targets, const std::vector<FBrowseRow>& Known, double WaitSec, bool Stock )
{
	int Fd = socket( AF_INET, SOCK_DGRAM, 0 );
	if( Fd < 0 ) return;
	int On = 1;
	setsockopt( Fd, SOL_SOCKET, SO_BROADCAST, &On, sizeof(On) );
	fcntl( Fd, F_SETFL, fcntl( Fd, F_GETFL, 0 ) | O_NONBLOCK );
	const BYTE Packet[5] = { 0x80, 0, 0, 0, 0 };		// header, then QI_Ping
	std::vector< std::pair<unsigned long long, double> > SentAt;	// (ip<<16 | port) -> when it was sent
	double Sent = Now();
	for( const sockaddr_in& T : Targets )
	{
		SentAt.push_back( std::make_pair( ( (unsigned long long)T.sin_addr.s_addr << 16 ) | T.sin_port, Now() ) );
		sendto( Fd, Packet, sizeof(Packet), 0, (const sockaddr*)&T, sizeof(T) );
	}
	std::sort( SentAt.begin(), SentAt.end() );
	double End = Now() + WaitSec;
	while( Current( Gen ) )
	{
		int Left = (int)( ( End - Now() ) * 1000 );
		if( Left <= 0 ) break;
		if( !WaitFd( Fd, POLLIN, Left > 200 ? 200 : Left ) ) continue;
		BYTE Buf[4096];
		sockaddr_in From = {};
		socklen_t FL = sizeof(From);
		int N = (int)recvfrom( Fd, Buf, sizeof(Buf), 0, (sockaddr*)&From, &FL );
		if( N < 6 || Buf[0] != 0x80 ) continue;
		TArray<BYTE> Body;
		Body.Add( N - 4 );
		appMemcpy( &Body(0), Buf + 4, N - 4 );
		FBufferReader R( Body );
		BYTE Command = 0;
		R << Command;
		if( Command != 0 ) continue;
		FServerResponseLine S;
		appMemzero( &S, sizeof(S) );
		R << S;
		if( R.IsError() ) continue;
		FBrowseRow Row = {};
		char Text[32];
		inet_ntop( AF_INET, &From.sin_addr, Text, sizeof(Text) );
		Row.Ip = Text;
		Row.QueryPort = ntohs( From.sin_port );
		Row.Port = S.Port ? S.Port : Row.QueryPort - 1;
		Row.Name = Utf8( S.ServerName ); Row.Map = Utf8( S.MapName ); Row.Game = Utf8( S.GameType );
		Row.Players = S.CurrentPlayers; Row.Max = S.MaxPlayers; Row.Flags = S.Flags;
		double When = Sent;
		unsigned long long Key = ( (unsigned long long)From.sin_addr.s_addr << 16 ) | From.sin_port;
		std::vector< std::pair<unsigned long long, double> >::iterator It = std::lower_bound( SentAt.begin(), SentAt.end(), std::make_pair( Key, -1.0 ) );
		if( It != SentAt.end() && It->first == Key ) When = It->second;
		Row.Ping = std::max( 1, (int)( ( Now() - When ) * 1000 ) );
		if( Stock && !IsStock( Row.Game ) ) continue;
		Row.Replied = true;
		Publish( Gen, Row );
	}
	close( Fd );
}

void* BrowseThread( void* Arg )
{
	intptr_t Packed = (intptr_t)Arg;
	int Gen = (int)( Packed >> 1 );
	bool Internet = ( Packed & 1 ) != 0;
	std::vector<sockaddr_in> Targets;
	std::vector<FBrowseRow> Known;

	if( Internet )
	{
		std::string Why;
		bool Ok = false;
		for( const char* Host : GMasters )
		{
			if( !Current( Gen ) ) return NULL;
			SetState( Gen, "run", std::string( "Serveur maître : " ) + Host );
			Known.clear();
			if( QueryMaster( Host, Known, Why ) ) { Ok = true; break; }
		}
		if( !Ok ) { SetState( Gen, "error", "Serveur maître injoignable (" + Why + ")" ); return NULL; }
		for( const FBrowseRow& R : Known )
		{
			sockaddr_in A = {};
			A.sin_family = AF_INET;
			A.sin_port = htons( R.QueryPort );
			if( inet_pton( AF_INET, R.Ip.c_str(), &A.sin_addr ) == 1 ) Targets.push_back( A );
		}
		SetState( Gen, "run", std::to_string( Known.size() ) + " serveurs : mesure du ping…" );
	}
	else
	{
		SetState( Gen, "run", "Recherche sur le réseau local…" );
		struct ifaddrs* Ifs = NULL;
		if( getifaddrs( &Ifs ) == 0 )
		{
			for( struct ifaddrs* I = Ifs; I; I = I->ifa_next )
			{
				if( !I->ifa_addr || I->ifa_addr->sa_family != AF_INET || !( I->ifa_flags & IFF_BROADCAST ) || !( I->ifa_flags & IFF_UP ) || !I->ifa_broadaddr ) continue;
				// Wi-Fi networks often do not carry broadcasts to phones: every address of the subnet is asked as well (default query port).
				if( I->ifa_netmask )
				{
					unsigned int Mask = ntohl( ( (sockaddr_in*)I->ifa_netmask )->sin_addr.s_addr );
					unsigned int Me = ntohl( ( (sockaddr_in*)I->ifa_addr )->sin_addr.s_addr );
					unsigned int Hosts = ~Mask;
					if( Mask != 0 && Hosts > 1 && Hosts <= 4095 )
						for( unsigned int H = 1; H < Hosts; H++ )
						{
							unsigned int Ip = ( Me & Mask ) | H;
							if( Ip == Me ) continue;
							sockaddr_in A = {};
							A.sin_family = AF_INET;
							A.sin_addr.s_addr = htonl( Ip );
							A.sin_port = htons( 7778 );
							Targets.push_back( A );
						}
				}
				// 10777 is the engine's LAN broadcast port (LANServerPort); 7778-7787 are the games' own query ports.
				for( int Port = 7778; Port <= 10777; Port += ( Port == 7787 ? 10777 - 7787 : 1 ) )
				{
					sockaddr_in A = *(sockaddr_in*)I->ifa_broadaddr;
					A.sin_port = htons( Port );
					Targets.push_back( A );
				}
			}
			freeifaddrs( Ifs );
		}
		sockaddr_in All = {};
		All.sin_family = AF_INET;
		All.sin_addr.s_addr = htonl( INADDR_BROADCAST );
		for( int Port = 7778; Port <= 10777; Port += ( Port == 7787 ? 10777 - 7787 : 1 ) ) { All.sin_port = htons( Port ); Targets.push_back( All ); }
	}

	PingAll( Gen, Targets, Known, Internet ? 4.0 : 3.0, Internet );
	// On a weak Wi-Fi the first packet to an address only makes the network look for it: a second pass gets the answers.
	if( !Internet && Current( Gen ) )
		PingAll( Gen, Targets, Known, 3.0, false );
	if( !Current( Gen ) ) return NULL;
	size_t Found;
	{
		std::lock_guard<std::mutex> L( GBrowseLock );
		Found = GBrowseRows.size();
	}
	SetState( Gen, "done", std::to_string( Found ) + ( Internet ? " serveurs en ligne" : " serveur(s) sur le réseau local" ) );
	return NULL;
}
}	// namespace

// The engine logs why a server turned the player away ("FailCode NEEDPW"...); FOutputDeviceFile keeps the last one.
extern "C" char GAndroidFailCode[128];
extern "C" char GAndroidDisconnect[192];

extern "C"
{

// The last FailCode line ("NEEDPW", "WRONGPW", "SERVERFULL"... then the engine's own words), or "". reset clears it.
JNIEXPORT jstring JNICALL
Java_com_ut2004_android_GameActivity_nativeFailCode( JNIEnv* Env, jclass, jboolean Reset )
{
	char Copy[128];
	memcpy( Copy, GAndroidFailCode, sizeof(Copy) );
	Copy[127] = 0;
	for( int i = 0; i < 127; i++ ) if( (unsigned char)Copy[i] >= 0x80 ) Copy[i] = '?';
	if( Reset ) GAndroidFailCode[0] = 0;
	return Env->NewStringUTF( Copy );
}


// The engine's words when a match over the network ended on its own ("Connexion perdue"...), Latin-1 turned to UTF-8; "" when none. Clears them.
JNIEXPORT jstring JNICALL
Java_com_ut2004_android_GameActivity_nativeDisconnect( JNIEnv* Env, jclass )
{
	std::string Out;
	for( const unsigned char* C = (const unsigned char*)GAndroidDisconnect; *C; C++ )
	{
		if( *C < 0x80 ) Out += (char)*C;
		else { Out += (char)( 0xC0 | ( *C >> 6 ) ); Out += (char)( 0x80 | ( *C & 0x3F ) ); }
	}
	GAndroidDisconnect[0] = 0;
	return Env->NewStringUTF( Out.c_str() );
}

JNIEXPORT void JNICALL
Java_com_ut2004_android_GameActivity_nativeBrowseStart( JNIEnv*, jclass, jint Mode )
{
	int Gen;
	{
		std::lock_guard<std::mutex> L( GBrowseLock );
		Gen = ++GBrowseGen;
		GBrowseRows.clear();
		GBrowseState = "run";
		GBrowseDetail = "";
	}
	pthread_t T;
	pthread_attr_t A;
	pthread_attr_init( &A );
	pthread_attr_setdetachstate( &A, PTHREAD_CREATE_DETACHED );
	intptr_t Packed = ( (intptr_t)Gen << 1 ) | ( Mode == 1 ? 1 : 0 );
	pthread_create( &T, &A, BrowseThread, (void*)Packed );
	pthread_attr_destroy( &A );
}

// First line: state TAB detail. Then one server per line: name, map, game, players, max, ping, ip, port, flags (TAB-separated).
JNIEXPORT jstring JNICALL
Java_com_ut2004_android_GameActivity_nativeBrowseRows( JNIEnv* Env, jclass )
{
	std::string Out;
	{
		std::lock_guard<std::mutex> L( GBrowseLock );
		Out = GBrowseState + "\t" + GBrowseDetail + "\n";
		std::vector<FBrowseRow> Rows = GBrowseRows;
		std::sort( Rows.begin(), Rows.end(), []( const FBrowseRow& A, const FBrowseRow& B )
		{
			// the most players first, then the best ping
			return A.Players != B.Players ? A.Players > B.Players : A.Ping < B.Ping;
		} );
		for( const FBrowseRow& R : Rows )
		{
			std::string Name = R.Name;
			for( char& C : Name ) if( C == '\t' || C == '\n' ) C = ' ';
			std::string Map = R.Map;
			for( char& C : Map ) if( C == '\t' || C == '\n' ) C = ' ';
			Out += Name + "\t" + Map + "\t" + R.Game + "\t" + std::to_string( R.Players ) + "\t" + std::to_string( R.Max ) + "\t"
				+ std::to_string( R.Ping ) + "\t" + R.Ip + "\t" + std::to_string( R.Port ) + "\t" + std::to_string( R.Flags ) + "\n";
		}
	}
	return Env->NewStringUTF( Out.c_str() );
}

// Is there a server at host:port (the game port; it is asked on the query port, the next one)? Blocks up to 2.5 s.
// "none" (no answer), "dns" (no such host), or "ok" TAB name TAB map TAB game TAB players TAB max TAB flags.
JNIEXPORT jstring JNICALL
Java_com_ut2004_android_GameActivity_nativeProbe( JNIEnv* Env, jclass, jstring Host, jint Port )
{
	std::string Result = "none";
	const char* H = Host ? Env->GetStringUTFChars( Host, 0 ) : NULL;
	if( H )
	{
		struct addrinfo Hints = {}, *Res = NULL;
		Hints.ai_family = AF_INET;
		Hints.ai_socktype = SOCK_DGRAM;
		if( getaddrinfo( H, NULL, &Hints, &Res ) != 0 || !Res )
			Result = "dns";
		else
		{
			sockaddr_in To = *(sockaddr_in*)Res->ai_addr;
			freeaddrinfo( Res );
			// The game port + 1, and the engine's other habit (+ 10 for an old query port): either may answer.
			int Ports[2] = { Port + 1, Port + 10 };
			int Fd = socket( AF_INET, SOCK_DGRAM, 0 );
			if( Fd >= 0 )
			{
				const BYTE Packet[5] = { 0x80, 0, 0, 0, 0 };
				double Sent = Now();
				for( int i = 0; i < 2; i++ )
				{
					To.sin_port = htons( Ports[i] );
					sendto( Fd, Packet, sizeof(Packet), 0, (const sockaddr*)&To, sizeof(To) );
				}
				double End = Sent + 2.5;
				while( Result == "none" && Now() < End )
				{
					if( !WaitFd( Fd, POLLIN, 200 ) ) continue;
					BYTE Buf[4096];
					int N = (int)recv( Fd, Buf, sizeof(Buf), 0 );
					if( N < 6 || Buf[0] != 0x80 ) continue;
					TArray<BYTE> Body;
					Body.Add( N - 4 );
					appMemcpy( &Body(0), Buf + 4, N - 4 );
					FBufferReader R( Body );
					BYTE Command = 0;
					R << Command;
					FServerResponseLine S;
					appMemzero( &S, sizeof(S) );
					R << S;
					if( Command != 0 || R.IsError() ) continue;
					Result = "ok\t" + Utf8( S.ServerName ) + "\t" + Utf8( S.MapName ) + "\t" + Utf8( S.GameType ) + "\t"
						+ std::to_string( S.CurrentPlayers ) + "\t" + std::to_string( S.MaxPlayers ) + "\t" + std::to_string( S.Flags );
				}
				close( Fd );
			}
		}
		Env->ReleaseStringUTFChars( Host, H );
	}
	return Env->NewStringUTF( Result.c_str() );
}

JNIEXPORT void JNICALL
Java_com_ut2004_android_GameActivity_nativeBrowseStop( JNIEnv*, jclass )
{
	std::lock_guard<std::mutex> L( GBrowseLock );
	++GBrowseGen;
	GBrowseState = "idle";
}

}	// extern "C"

#endif
