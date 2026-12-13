package rep_api

import (
	"context"
	"fmt"
	"strings"

	"google.golang.org/protobuf/encoding/protowire"
)

// UserVideo is a video posted to a user's video page.  The API type is not
// part of the generated schema in this repository, so it is decoded from the
// small protobuf subset used by ListUserVideosV2.
type UserVideo struct {
	VideoID          string
	UserID           string
	VideoURL         string
	CardID           string
	QuestionerID     string
	QuestionerUnique string
	QuestionerName   string
	Question         string
	CreateTime       int64
	UpdateTime       int64
}

func ListUserVideos(ctx context.Context, userID, pageToken string, pageSize int32) ([]UserVideo, string, error) {
	body := appendStringField(nil, 1, userID)
	body = protowire.AppendTag(body, 2, protowire.VarintType)
	body = protowire.AppendVarint(body, uint64(pageSize))
	if strings.TrimSpace(pageToken) != "" {
		body = appendStringField(body, 3, pageToken)
	}
	response, err := GetRepliveRaw(ctx, "user.v1.LiveService/ListUserVideosV2", body)
	if err != nil {
		return nil, "", err
	}
	return decodeUserVideoPage(response)
}

func appendStringField(dst []byte, number protowire.Number, value string) []byte {
	dst = protowire.AppendTag(dst, number, protowire.BytesType)
	return protowire.AppendString(dst, value)
}

func decodeUserVideoPage(data []byte) ([]UserVideo, string, error) {
	videos := make([]UserVideo, 0)
	cards := make(map[string]userVideoCard)
	nextToken := ""
	for len(data) > 0 {
		number, typ, n := protowire.ConsumeTag(data)
		if n < 0 {
			return nil, "", fmt.Errorf("decode user video page tag: %v", protowire.ParseError(n))
		}
		data = data[n:]
		switch {
		case number == 1 && typ == protowire.BytesType:
			value, size := protowire.ConsumeBytes(data)
			if size < 0 {
				return nil, "", fmt.Errorf("decode user video: %v", protowire.ParseError(size))
			}
			video, err := decodeUserVideo(value)
			if err != nil {
				return nil, "", err
			}
			videos = append(videos, video)
			data = data[size:]
		case number == 2 && typ == protowire.BytesType:
			value, size := protowire.ConsumeBytes(data)
			if size < 0 {
				return nil, "", fmt.Errorf("decode user video card: %v", protowire.ParseError(size))
			}
			card, err := decodeUserVideoCard(value)
			if err != nil {
				return nil, "", err
			}
			if card.id != "" {
				cards[card.id] = card
			}
			data = data[size:]
		case number == 4 && typ == protowire.BytesType:
			value, size := protowire.ConsumeString(data)
			if size < 0 {
				return nil, "", fmt.Errorf("decode user video page token: %v", protowire.ParseError(size))
			}
			nextToken = value
			data = data[size:]
		default:
			size := protowire.ConsumeFieldValue(number, typ, data)
			if size < 0 {
				return nil, "", fmt.Errorf("skip user video page field: %v", protowire.ParseError(size))
			}
			data = data[size:]
		}
	}
	for i := range videos {
		if card, ok := cards[videos[i].CardID]; ok {
			videos[i].QuestionerID = card.questionerID
			videos[i].QuestionerUnique = card.questionerUnique
			videos[i].QuestionerName = card.questionerName
			videos[i].Question = card.question
		}
	}
	return videos, nextToken, nil
}

type userVideoCard struct {
	id               string
	questionerID     string
	questionerUnique string
	questionerName   string
	question         string
}

func decodeUserVideo(data []byte) (UserVideo, error) {
	video := UserVideo{}
	for len(data) > 0 {
		number, typ, n := protowire.ConsumeTag(data)
		if n < 0 {
			return video, fmt.Errorf("decode user video tag: %v", protowire.ParseError(n))
		}
		data = data[n:]
		if typ == protowire.BytesType {
			value, size := protowire.ConsumeString(data)
			if size < 0 {
				return video, fmt.Errorf("decode user video string: %v", protowire.ParseError(size))
			}
			switch number {
			case 1:
				video.VideoID = value
			case 2:
				video.UserID = value
			case 3:
				video.CardID = value
			case 4:
				video.VideoURL = value
			}
			if number == 20 || number == 100 || number == 101 {
				stamp, stampSize := protowire.ConsumeBytes(data)
				if stampSize < 0 {
					return video, fmt.Errorf("decode user video timestamp: %v", protowire.ParseError(stampSize))
				}
				seconds := decodeTimestampSeconds(stamp)
				if number == 100 {
					video.CreateTime = seconds
				} else if number == 101 {
					video.UpdateTime = seconds
				}
				data = data[stampSize:]
				continue
			}
			data = data[size:]
			continue
		}
		if typ == protowire.VarintType {
			_, size := protowire.ConsumeVarint(data)
			if size < 0 {
				return video, fmt.Errorf("decode user video number: %v", protowire.ParseError(size))
			}
			data = data[size:]
			continue
		}
		size := protowire.ConsumeFieldValue(number, typ, data)
		if size < 0 {
			return video, fmt.Errorf("skip user video field: %v", protowire.ParseError(size))
		}
		data = data[size:]
	}
	return video, nil
}

func decodeUserVideoCard(data []byte) (userVideoCard, error) {
	card := userVideoCard{}
	for len(data) > 0 {
		number, typ, n := protowire.ConsumeTag(data)
		if n < 0 {
			return card, fmt.Errorf("decode user video card tag: %v", protowire.ParseError(n))
		}
		data = data[n:]
		if typ != protowire.BytesType {
			size := protowire.ConsumeFieldValue(number, typ, data)
			if size < 0 {
				return card, fmt.Errorf("skip user video card field: %v", protowire.ParseError(size))
			}
			data = data[size:]
			continue
		}
		value, size := protowire.ConsumeBytes(data)
		if size < 0 {
			return card, fmt.Errorf("decode user video card bytes: %v", protowire.ParseError(size))
		}
		if number == 1 {
			card.id = string(value)
		} else if number == 2 {
			if err := decodeUserVideoCardInfo(value, &card); err != nil {
				return card, err
			}
		}
		data = data[size:]
	}
	return card, nil
}

func decodeUserVideoCardInfo(data []byte, card *userVideoCard) error {
	for len(data) > 0 {
		number, typ, n := protowire.ConsumeTag(data)
		if n < 0 {
			return fmt.Errorf("decode user video card info tag: %v", protowire.ParseError(n))
		}
		data = data[n:]
		if typ != protowire.BytesType {
			size := protowire.ConsumeFieldValue(number, typ, data)
			if size < 0 {
				return fmt.Errorf("skip user video card info field: %v", protowire.ParseError(size))
			}
			data = data[size:]
			continue
		}
		value, size := protowire.ConsumeBytes(data)
		if size < 0 {
			return fmt.Errorf("decode user video card info bytes: %v", protowire.ParseError(size))
		}
		switch number {
		case 3:
			for len(value) > 0 {
				profileNumber, profileType, profileTagSize := protowire.ConsumeTag(value)
				if profileTagSize < 0 {
					return fmt.Errorf("decode user video profile tag: %v", protowire.ParseError(profileTagSize))
				}
				value = value[profileTagSize:]
				if profileType != protowire.BytesType {
					skip := protowire.ConsumeFieldValue(profileNumber, profileType, value)
					if skip < 0 {
						return fmt.Errorf("skip user video profile field: %v", protowire.ParseError(skip))
					}
					value = value[skip:]
					continue
				}
				profileValue, profileSize := protowire.ConsumeString(value)
				if profileSize < 0 {
					return fmt.Errorf("decode user video profile string: %v", protowire.ParseError(profileSize))
				}
				switch profileNumber {
				case 1:
					card.questionerID = profileValue
				case 2:
					card.questionerUnique = profileValue
				case 3:
					card.questionerName = profileValue
				}
				value = value[profileSize:]
			}
		case 6:
			card.question = string(value)
		}
		data = data[size:]
	}
	return nil
}

func decodeTimestampSeconds(data []byte) int64 {
	for len(data) > 0 {
		number, typ, n := protowire.ConsumeTag(data)
		if n < 0 {
			return 0
		}
		data = data[n:]
		if typ == protowire.VarintType {
			value, size := protowire.ConsumeVarint(data)
			if size < 0 {
				return 0
			}
			if number == 1 {
				return int64(value)
			}
			data = data[size:]
			continue
		}
		size := protowire.ConsumeFieldValue(number, typ, data)
		if size < 0 {
			return 0
		}
		data = data[size:]
	}
	return 0
}
