package dal

type FollowedUser struct {
	UserID      string
	DisplayName string
}

func ListFollowedUsers() ([]FollowedUser, error) {
	users := make([]FollowedUser, 0)
	err := db.Table("oshis AS o").
		Select("o.user_id, o.display_name").
		Joins("JOIN followings AS f ON f.oshi_id = o.oshi_id").
		Where("o.user_id <> ''").
		Group("o.user_id, o.display_name").
		Order("o.display_name ASC").
		Scan(&users).Error
	return users, err
}

func GetFollowedUser(userID string) (FollowedUser, error) {
	var user FollowedUser
	err := db.Table("oshis AS o").
		Select("o.user_id, o.display_name").
		Joins("JOIN followings AS f ON f.oshi_id = o.oshi_id").
		Where("o.user_id = ?", userID).
		Limit(1).
		Scan(&user).Error
	return user, err
}
