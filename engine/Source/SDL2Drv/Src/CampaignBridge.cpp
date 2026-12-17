/*=============================================================================
	CampaignBridge.cpp: the single-player campaign for the Android console menu.

	The campaign is UnrealScript (xGame.UT2K4GameProfile and its ladders); its official pages are made for a mouse.
	The console menu draws its own, and asks for the same things the official pages do, through this bridge: create,
	load and delete a profile, read where it stands, start the next match of a ladder (hiring the teammates it
	needs). Each request is a line of tab-separated words, answered by lines of text; it runs on the engine
	thread (SDL2Viewport.cpp calls AndroidCampaignRequest from its tick), so script runs where it always does.
=============================================================================*/

#if defined(__ANDROID__)

#include "SDL2Drv.h"

#include <string>
#include <vector>
#include <memory>
#include <mutex>
#include <condition_variable>
#include <chrono>
#include <jni.h>

namespace
{

// ---- strings ------------------------------------------------------------------------------------------

std::string Narrow( const FString& S )
{
	std::string Out;
	for( const TCHAR* P = *S; *P; P++ )
	{
		unsigned C = (unsigned char)*P;
		if( C < 0x20 ) { Out += ' '; continue; }
		if( C < 0x80 ) Out += (char)C;
		else { Out += (char)(0xC0 | (C >> 6)); Out += (char)(0x80 | (C & 0x3F)); }
	}
	return Out;
}

FString Wide( const std::string& S ) { return FString( appFromAnsi( S.c_str() ) ); }

std::vector<std::string> Split( const std::string& S, char Sep )
{
	std::vector<std::string> Out;
	size_t Start = 0;
	for( ;; )
	{
		size_t At = S.find( Sep, Start );
		if( At == std::string::npos ) { Out.push_back( S.substr( Start ) ); break; }
		Out.push_back( S.substr( Start, At - Start ) );
		Start = At + 1;
	}
	return Out;
}

// ---- reflection ---------------------------------------------------------------------------------------

struct FContext
{
	APlayerController*	PC;
	AGameInfo*			Game;
	ALevelInfo*			Level;
	UClass*				ProfileClass;
};

UProperty* FindProp( UObject* O, const TCHAR* Name )
{
	if( !O ) return NULL;
	FName Wanted( Name, FNAME_Find );
	if( Wanted == NAME_None ) return NULL;
	for( TFieldIterator<UProperty> It( O->GetClass() ); It; ++It )
		if( It->GetFName() == Wanted )
			return *It;
	return NULL;
}

// A property's value as text ("" when there is none); Index picks an element of a static array.
std::string GetProp( UObject* O, const TCHAR* Name, INT Index = 0 )
{
	UProperty* P = FindProp( O, Name );
	if( !P || Index < 0 || Index >= P->ArrayDim ) return "";
	TCHAR Buffer[4096];
	Buffer[0] = 0;
	P->ExportTextItem( Buffer, (BYTE*)O + P->Offset + Index * P->ElementSize, NULL, 0 );
	std::string Text = Narrow( FString( Buffer ) );
	if( Text.size() >= 2 && Text[0] == '"' && Text[Text.size() - 1] == '"' ) Text = Text.substr( 1, Text.size() - 2 );
	return Text;
}

INT GetInt( UObject* O, const TCHAR* Name, INT Index = 0 ) { return atoi( GetProp( O, Name, Index ).c_str() ); }

UBOOL SetProp( UObject* O, const TCHAR* Name, const std::string& Text, INT Index = 0 )
{
	UProperty* P = FindProp( O, Name );
	if( !P || Index < 0 || Index >= P->ArrayDim ) return 0;
	FString Value = Wide( Text );
	P->ImportText( *Value, (BYTE*)O + P->Offset + Index * P->ElementSize, 0 );
	return 1;
}

// Calls a script function by name. Arguments are text, except "@pc", "@game", "@level", "@profile", "@profileclass",
// "@none" (objects). The answer is the return value as text; an object comes back as "1" when set, "" when none.
// Parameters not given stay zero (an optional one), out parameters are not supported.
UObject* GLastObject = NULL;

std::string Call( FContext& C, UObject* O, const TCHAR* Name, const std::vector<std::string>& Args )
{
	GLastObject = NULL;
	if( !O ) return "";
	UFunction* F = O->FindFunction( FName( Name, FNAME_Find ) );
	if( !F ) { debugf( TEXT("Campaign: no function %s"), Name ); return ""; }
	BYTE* Buffer = (BYTE*)appAlloca( F->ParmsSize + 16 );
	appMemzero( Buffer, F->ParmsSize + 16 );
	size_t Next = 0;
	UProperty* Return = NULL;
	for( TFieldIterator<UProperty> It( F ); It && ( It->PropertyFlags & CPF_Parm ); ++It )
	{
		if( It->PropertyFlags & CPF_ReturnParm ) { Return = *It; continue; }
		if( Next >= Args.size() ) continue;
		const std::string& A = Args[Next++];
		BYTE* Slot = Buffer + It->Offset;
		if( Cast<UObjectProperty>( *It ) )
		{
			UObject* Value = NULL;
			if( A == "@pc" ) Value = C.PC;
			else if( A == "@game" ) Value = C.Game;
			else if( A == "@level" ) Value = C.Level;
			else if( A == "@profile" ) Value = C.Game ? C.Game->CurrentGameProfile : NULL;
			else if( A == "@profileclass" ) Value = C.ProfileClass;
			*(UObject**)Slot = Value;
		}
		else
		{
			FString Text = Wide( A );
			It->ImportText( *Text, Slot, 0 );
		}
	}
	O->ProcessEvent( F, Buffer );
	std::string Result;
	if( Return )
	{
		if( Cast<UObjectProperty>( Return ) )
		{
			GLastObject = *(UObject**)( Buffer + Return->Offset );
			Result = GLastObject ? "1" : "";
		}
		else
		{
			TCHAR Text[1024];
			Text[0] = 0;
			Return->ExportTextItem( Text, Buffer + Return->Offset, NULL, 0 );
			Result = Narrow( FString( Text ) );
			if( Result.size() >= 2 && Result[0] == '"' ) Result = Result.substr( 1, Result.size() - 2 );
		}
	}
	for( TFieldIterator<UProperty> It( F ); It && ( It->PropertyFlags & CPF_Parm ); ++It )
		It->DestroyValue( Buffer + It->Offset );
	return Result;
}

std::string Call( FContext& C, UObject* O, const TCHAR* Name )
{
	return Call( C, O, Name, std::vector<std::string>() );
}

std::string Call( FContext& C, UObject* O, const TCHAR* Name, const std::string& A )
{
	return Call( C, O, Name, std::vector<std::string>( 1, A ) );
}

std::string Call( FContext& C, UObject* O, const TCHAR* Name, const std::string& A, const std::string& B )
{
	std::vector<std::string> V;
	V.push_back( A ); V.push_back( B );
	return Call( C, O, Name, V );
}

std::string Call( FContext& C, UObject* O, const TCHAR* Name, const std::string& A, const std::string& B, const std::string& D )
{
	std::vector<std::string> V;
	V.push_back( A ); V.push_back( B ); V.push_back( D );
	return Call( C, O, Name, V );
}

// ---- the campaign -------------------------------------------------------------------------------------

std::string ProfileFolderPattern() { return "../Saves/SP_*.uvx"; }
std::string Pk( const std::string& Name ) { return "SP_" + Name; }   // the package (file) of a profile

std::string ListProfiles()
{
	// Profiles this menu made before it used the official names (<name>.uvx): renamed to SP_<name>.uvx.
	TArray<FString> Old = GFileManager->FindFiles( TEXT("../Saves/*.uvx"), 1, 0 );
	for( INT i = 0; i < Old.Num(); i++ )
		if( Old(i).Left( 3 ) != TEXT("SP_") )
			GFileManager->Move( *( FString( TEXT("../Saves/SP_") ) + Old(i) ), *( FString( TEXT("../Saves/") ) + Old(i) ) );
	std::string Out;
	TArray<FString> Files = GFileManager->FindFiles( *Wide( ProfileFolderPattern() ), 1, 0 );
	for( INT i = 0; i < Files.Num(); i++ )
	{
		FString Name = Files(i);
		INT Dot = Name.InStr( TEXT("."), 1 );
		if( Dot > 0 ) Name = Name.Left( Dot );
		Out += Narrow( Name.Mid( 3 ) ) + "\n";
	}
	return Out;
}

UObject* LoadProfile( FContext& C, const std::string& Name )
{
	Call( C, C.Game, TEXT("LoadDataObject"), "@profileclass", "GameProfile", Pk( Name ) );
	return GLastObject;
}

// Makes it the profile of the running game, the way the official page does.
void MakeCurrent( FContext& C, UObject* GP, const std::string& Name, bool Created )
{
	C.Game->CurrentGameProfile = (UGameProfile*)GP;
	if( Created ) Call( C, GP, TEXT("CreateProfile"), "@pc" );
	else Call( C, GP, TEXT("LoadProfile"), "@pc" );
	Call( C, GP, TEXT("Initialize"), "@game", Name );
}

std::string Status( FContext& C )
{
	UObject* GP = C.Game ? C.Game->CurrentGameProfile : NULL;
	if( !GP ) return "none\n";
	std::string Out = "profile\n";
	Out += "name\t" + GetProp( GP, TEXT("PlayerName") ) + "\n";
	Out += "package\t" + GetProp( GP, TEXT("PackageName") ) + "\n";
	Out += "team\t" + GetProp( GP, TEXT("TeamName") ) + "\n";
	Out += "character\t" + GetProp( GP, TEXT("PlayerCharacter") ) + "\n";
	Out += "difficulty\t" + GetProp( GP, TEXT("BaseDifficulty") ) + "\n";
	Out += "balance\t" + GetProp( GP, TEXT("Balance") ) + "\n";
	Out += "wins\t" + GetProp( GP, TEXT("Wins") ) + "\n";
	Out += "matches\t" + GetProp( GP, TEXT("Matches") ) + "\n";
	Out += "kills\t" + GetProp( GP, TEXT("Kills") ) + "\n";
	Out += "deaths\t" + GetProp( GP, TEXT("Deaths") ) + "\n";
	Out += "completed\t" + GetProp( GP, TEXT("bCompleted") ) + "\n";
	// the roster, as the engine's own array text: ("A","B",...)
	Out += "roster\t" + GetProp( GP, TEXT("PlayerTeam") ) + "\n";
	// the last match
	Out += "last\t" + GetProp( GP, TEXT("lmdMap") ) + "\t" + GetProp( GP, TEXT("lmdGameType") ) + "\t" + GetProp( GP, TEXT("lmdEnemyTeam") ) + "\t"
		+ GetProp( GP, TEXT("lmdWonMatch") ) + "\t" + GetProp( GP, TEXT("lmdBalanceChange") ) + "\t" + GetProp( GP, TEXT("lmdPrizeMoney") ) + "\t"
		+ GetProp( GP, TEXT("lmdTotalBonusMoney") ) + "\t" + GetProp( GP, TEXT("lmdGameTime") ) + "\n";
	// the ladders: id, progress (-1 locked), length, and the next match
	std::string Progress = GetProp( GP, TEXT("LadderProgress") );		// (1,-1,-1,...)
	std::vector<std::string> P;
	{
		std::string Digits;
		for( size_t i = 0; i <= Progress.size(); i++ )
		{
			char Ch = i < Progress.size() ? Progress[i] : ',';
			if( Ch == '(' || Ch == ')' ) continue;
			if( Ch == ',' ) { P.push_back( Digits ); Digits.clear(); }
			else Digits += Ch;
		}
	}
	// A won match can open a ladder ("OPEN DOM;..." in its special event): the official menu applies that right after the
	// match, which this menu does not go through. So the ladders that the matches already won open are opened here.
	{
		static const char* const Names[] = { "DM", "TDM", "CTF", "BR", "DOM", "AS" };
		bool Opened = false;
		for( int Id = 0; Id < 6 && Id < (int)P.size(); Id++ )
		{
			int Won = atoi( P[Id].c_str() );
			for( int R = 0; R < Won; R++ )
			{
				Call( C, GP, TEXT("GetMatchInfo"), std::to_string( Id ), std::to_string( R ) );
				UObject* M = GLastObject;
				if( !M ) continue;
				std::string Event = GetProp( M, TEXT("SpecialEvent") );
				for( int T = 1; T < 6; T++ )
				{
					if( T >= (int)P.size() || atoi( P[T].c_str() ) >= 0 ) continue;
					if( Event.find( std::string( "OPEN " ) + Names[T] ) == std::string::npos ) continue;
					Call( C, GP, TEXT("enableLadder"), std::to_string( T ) );
					P[T] = "0";
					Opened = true;
				}
			}
		}
		if( P.size() > 6 && atoi( P[6].c_str() ) < 0 && Call( C, GP, TEXT("openChampionshipLadder") ) == "True" )
		{
			Call( C, GP, TEXT("enableLadder"), "6" );
			P[6] = "0";
			Opened = true;
		}
		if( Opened ) Call( C, C.Game, TEXT("SavePackage"), GetProp( GP, TEXT("PackageName") ) );
	}
	for( int Id = 0; Id < 7 && Id < (int)P.size(); Id++ )
	{
		int Rung = atoi( P[Id].c_str() );
		std::string Length = Call( C, GP, TEXT("LengthOfLadder"), std::to_string( Id ) );
		std::string Match;
		if( Rung >= 0 )
		{
			// the match at this rung: asked the way the menus ask (CurrentMenuRung is the rung the menu is on)
			Call( C, GP, TEXT("GetMatchInfo"), std::to_string( Id ), std::to_string( Rung ) );
			UObject* M = GLastObject;
			if( M )
			{
				Match = GetProp( M, TEXT("LevelName") ) + "\t" + GetProp( M, TEXT("GameType") ) + "\t" + GetProp( M, TEXT("EnemyTeamName") ) + "\t"
					+ GetProp( M, TEXT("EntryFee") ) + "\t" + GetProp( M, TEXT("PrizeMoney") ) + "\t" + GetProp( M, TEXT("NumBots") );
			}
		}
		Out += "ladder\t" + std::to_string( Id ) + "\t" + std::to_string( Rung ) + "\t" + Length + "\t" + Match + "\n";
	}
	return Out;
}

// Splits the text of a static array or a dynamic one, "(a,b,c)", into its elements (quotes dropped).
std::vector<std::string> Elements( const std::string& Text )
{
	std::vector<std::string> Out;
	std::string Item;
	bool Quoted = false;
	for( size_t i = 0; i < Text.size(); i++ )
	{
		char Ch = Text[i];
		if( Ch == '"' ) { Quoted = !Quoted; continue; }
		if( !Quoted && ( Ch == '(' || Ch == ')' ) ) continue;
		if( !Quoted && Ch == ',' ) { Out.push_back( Item ); Item.clear(); continue; }
		Item += Ch;
	}
	if( !Item.empty() || !Out.empty() ) Out.push_back( Item );
	return Out;
}

std::string Play( FContext& C, int Ladder, const std::string& Candidates, int Rung = -1 )
{
	UObject* GP = C.Game ? C.Game->CurrentGameProfile : NULL;
	if( !GP ) return "error\tno profile\n";
	std::vector<std::string> Progress = Elements( GetProp( GP, TEXT("LadderProgress") ) );
	if( Ladder < 0 || Ladder >= (int)Progress.size() || atoi( Progress[Ladder].c_str() ) < 0 ) return "error\tlocked\n";
	// the match to play: the next one of this ladder
	SetProp( GP, TEXT("CurrentLadder"), std::to_string( Ladder ) );
	// Rung >= 0: a match already played, again (the game does not move the ladder on for it, LadderProgress > rung)
	std::string RungText = ( Rung >= 0 && Rung < atoi( Progress[Ladder].c_str() ) ) ? std::to_string( Rung ) : Progress[Ladder];
	SetProp( GP, TEXT("CurrentMenuRung"), RungText );
	Call( C, GP, TEXT("GetMatchInfo"), std::to_string( Ladder ), RungText );
	UObject* M = GLastObject;
	if( !M ) return "error\tno match\n";
	// the teammates it needs: half the bots, in a team game
	std::string GameType = GetProp( M, TEXT("GameType") );
	bool Team = Call( C, GP, TEXT("IsTeamGametype"), GameType ) == "True";
	int Needed = Team ? atoi( GetProp( M, TEXT("NumBots") ).c_str() ) / 2 : 0;
	if( Needed > 0 )
	{
		std::vector<std::string> Names = Split( Candidates, ',' );
		for( size_t i = 0; i < Names.size(); i++ )
		{
			int Have = 0;
			std::vector<std::string> Roster = Elements( GetProp( GP, TEXT("PlayerTeam") ) );
			for( size_t k = 0; k < Roster.size(); k++ ) if( !Roster[k].empty() ) Have++;
			if( Have >= Needed ) break;
			if( !Names[i].empty() ) Call( C, GP, TEXT("AddTeammate"), Names[i] );
		}
		// the line-up: the teammates in the order they were hired
		for( int k = 0; k < 4; k++ ) SetProp( GP, TEXT("PlayerLineup"), std::to_string( k ), k );
	}
	int Balance = GetInt( GP, TEXT("Balance") );
	int Entry = GetInt( M, TEXT("EntryFee") );
	if( Balance < Entry ) return "error\tfunds\t" + std::to_string( Entry ) + "\n";
	Call( C, C.Game, TEXT("SavePackage"), GetProp( GP, TEXT("PackageName") ) );
	std::vector<std::string> Args;
	Args.push_back( std::to_string( Ladder ) );
	Args.push_back( "@level" );
	Call( C, GP, TEXT("StartNewMatch"), Args );
	return "ok\n";
}

}	// namespace

// The scoreboard of the match being played (also when it is a server's): the game, the teams, the players.
std::string Scores( APlayerController* PC )
{
	if( !PC || !PC->Level ) return "error\tno game\n";
	AGameReplicationInfo* G = PC->Level->GRI;
	if( !G ) return "error\tno scoreboard\n";
	std::string Out = "scores\n";
	Out += "game\t" + Narrow( G->GameName ) + "\t" + ( G->bTeamGame ? "1" : "0" ) + "\t" + std::to_string( G->GoalScore ) + "\t"
		+ std::to_string( G->TimeLimit ) + "\t" + std::to_string( G->RemainingTime ) + "\t" + std::to_string( G->ElapsedTime ) + "\n";
	for( int T = 0; T < 2; T++ )
		if( G->Teams[T] )
			Out += "team\t" + std::to_string( T ) + "\t" + GetProp( G->Teams[T], TEXT("TeamName") ) + "\t" + GetProp( G->Teams[T], TEXT("Score") ) + "\n";
	for( INT i = 0; i < G->PRIArray.Num(); i++ )
	{
		APlayerReplicationInfo* R = G->PRIArray(i);
		if( !R ) continue;
		bool Spectator = R->bIsSpectator || R->bOnlySpectator;
		Out += "player\t" + Narrow( R->PlayerName ) + "\t" + GetProp( R, TEXT("Score") ) + "\t" + GetProp( R, TEXT("Deaths") ) + "\t"
			+ std::to_string( R->Kills ) + "\t" + ( R->Team ? GetProp( R->Team, TEXT("TeamIndex") ) : std::string( "-1" ) ) + "\t"
			+ ( R->bBot ? "1" : "0" ) + "\t" + ( Spectator ? "1" : "0" ) + "\t" + std::to_string( (int)R->Ping ) + "\t"
			+ ( R == PC->PlayerReplicationInfo ? "1" : "0" ) + "\n";
	}
	return Out;
}

// The request is "verb TAB args...". Called by the engine thread.
std::string AndroidCampaignRequest( APlayerController* PC, const std::string& Request )
{
	if( Request == "scores" ) return Scores( PC );
	if( !PC || !PC->Level || !PC->Level->Game ) return "error\tno game\n";
	FContext C;
	C.PC = PC;
	C.Level = PC->Level;
	C.Game = PC->Level->Game;
	C.ProfileClass = UObject::StaticLoadClass( UGameProfile::StaticClass(), NULL, TEXT("xGame.UT2K4GameProfile"), NULL, LOAD_NoWarn, NULL );
	if( !C.ProfileClass ) return "error\tno profile class\n";
	std::vector<std::string> A = Split( Request, '\t' );
	const std::string& Verb = A[0];
	if( Verb == "profiles" ) return ListProfiles();
	if( Verb == "status" ) return Status( C );
	if( Verb == "load" && A.size() >= 2 )
	{
		UObject* GP = LoadProfile( C, A[1] );
		if( !GP ) return "error\tnot found\n";
		MakeCurrent( C, GP, Pk( A[1] ), false );
		return Status( C );
	}
	if( Verb == "delete" && A.size() >= 2 )
	{
		Call( C, C.Game, TEXT("DeleteDataObject"), "@profileclass", "GameProfile", Pk( A[1] ) );
		if( C.Game->CurrentGameProfile && GetProp( C.Game->CurrentGameProfile, TEXT("PackageName") ) == Pk( A[1] ) ) C.Game->CurrentGameProfile = NULL;
		return "ok\n";
	}
	if( Verb == "close" )
	{
		C.Game->CurrentGameProfile = NULL;
		return "ok\n";
	}
	if( Verb == "create" && A.size() >= 6 )
	{
		// name, team, difficulty, character, symbol
		if( LoadProfile( C, A[1] ) ) return "error\texists\n";
		Call( C, C.Game, TEXT("CreateDataObject"), "@profileclass", "GameProfile", Pk( A[1] ) );
		UObject* GP = GLastObject;
		if( !GP ) return "error\tcannot create\n";
		SetProp( GP, TEXT("PlayerName"), A[1] );
		SetProp( GP, TEXT("TeamName"), A[2] );
		SetProp( GP, TEXT("BaseDifficulty"), A[3] );
		SetProp( GP, TEXT("PlayerCharacter"), A[4] );
		SetProp( GP, TEXT("TeamSymbolName"), A[5] );
		MakeCurrent( C, GP, Pk( A[1] ), true );
		SetProp( GP, TEXT("bInLadderGame"), "True" );
		std::string Saved = Call( C, C.Game, TEXT("SavePackage"), Pk( A[1] ) );
		debugf( TEXT("Campaign: profile %s saved: %s"), *Wide( A[1] ), *Wide( Saved ) );
		return Status( C );
	}
	if( Verb == "play" && A.size() >= 2 ) return Play( C, atoi( A[1].c_str() ), A.size() >= 3 ? A[2] : std::string(), A.size() >= 4 ? atoi( A[3].c_str() ) : -1 );
	if( Verb == "rungs" && A.size() >= 2 )
	{
		// the matches of a ladder already played: rung, map, game, enemy, entry fee, prize, bots
		UObject* GP = C.Game ? C.Game->CurrentGameProfile : NULL;
		if( !GP ) return "error\tno profile\n";
		int Ladder = atoi( A[1].c_str() );
		std::vector<std::string> Progress = Elements( GetProp( GP, TEXT("LadderProgress") ) );
		if( Ladder < 0 || Ladder >= (int)Progress.size() ) return "error\tunknown\n";
		int Done = atoi( Progress[Ladder].c_str() );
		std::string Out = "rungs\n";
		for( int R = 0; R < Done; R++ )
		{
			Call( C, GP, TEXT("GetMatchInfo"), std::to_string( Ladder ), std::to_string( R ) );
			UObject* M = GLastObject;
			if( !M ) continue;
			Out += "rung\t" + std::to_string( R ) + "\t" + GetProp( M, TEXT("LevelName") ) + "\t" + GetProp( M, TEXT("GameType") ) + "\t"
				+ GetProp( M, TEXT("EnemyTeamName") ) + "\t" + GetProp( M, TEXT("EntryFee") ) + "\t" + GetProp( M, TEXT("PrizeMoney") ) + "\t"
				+ GetProp( M, TEXT("NumBots") ) + "\n";
		}
		return Out;
	}
	return "error\tunknown\n";
}

// ---- from Java to the engine thread and back -----------------------------------------------------------

namespace
{
struct FPending
{
	std::string Request, Answer;
	bool Done = false;
};
std::mutex GPendingLock;
std::condition_variable GPendingDone;
std::vector< std::shared_ptr<FPending> > GPending;
}

// Run the requests Java has queued; called from the engine thread, once per tick.
void AndroidCampaignTick( APlayerController* PC )
{
	std::vector< std::shared_ptr<FPending> > Work;
	{
		std::lock_guard<std::mutex> L( GPendingLock );
		Work.swap( GPending );
	}
	for( size_t i = 0; i < Work.size(); i++ )
	{
		std::string Answer = AndroidCampaignRequest( PC, Work[i]->Request );
		{
			std::lock_guard<std::mutex> L( GPendingLock );
			Work[i]->Answer = Answer;
			Work[i]->Done = true;
		}
		GPendingDone.notify_all();
	}
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ut2004_android_GameActivity_nativeCampaign( JNIEnv* Env, jclass, jstring Request )
{
	const char* Chars = Request ? Env->GetStringUTFChars( Request, 0 ) : NULL;
	std::shared_ptr<FPending> P( new FPending );
	P->Request = Chars ? Chars : "";
	if( Chars ) Env->ReleaseStringUTFChars( Request, Chars );
	{
		std::lock_guard<std::mutex> L( GPendingLock );
		GPending.push_back( P );
	}
	std::string Answer = "error\ttimeout\n";
	{
		std::unique_lock<std::mutex> L( GPendingLock );
		if( GPendingDone.wait_for( L, std::chrono::seconds( 20 ), [&] { return P->Done; } ) ) Answer = P->Answer;
	}
	return Env->NewStringUTF( Answer.c_str() );
}

#endif
